package app.msgr.android.ui.safety

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The "Scan" viewfinder (MSGR-2.6-ANDROID): a CameraX preview whose frames go to ML Kit's BUNDLED barcode model,
 * restricted to QR codes, and the text of the first code read goes to [onScanned] on the main thread. Frames are
 * analysed on device and dropped — never stored, never sent. The screen depends only on [onScanned], so tests inject
 * payloads without a camera.
 *
 * Asks for CAMERA when it is not granted; refused, it explains that comparing the 60 digits works just as well. The
 * grant is re-read on every resume of [lifecycleOwner], so allowing it in Settings and coming back opens the camera; a
 * camera that cannot be bound shows an error instead of a blank viewfinder. The screen's Cancel leaves either state.
 */
@Composable
fun SafetyNumberScanner(
    lifecycleOwner: LifecycleOwner,
    onScanned: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasCameraPermission()) }
    var refused by remember { mutableStateOf(false) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            granted = ok
            refused = !ok
        }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.CAMERA)
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && context.hasCameraPermission()) {
                    granted = true
                    refused = false
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    when {
        granted -> CameraPreview(lifecycleOwner, onScanned, modifier)
        refused -> Explanation(R.string.camera_permission_rationale, SafetyNumberTags.CAMERA_DENIED, modifier)
        else -> Unit // the permission dialog is up
    }
}

@Composable
private fun Explanation(
    @StringRes text: Int,
    tag: String,
    modifier: Modifier,
) {
    Text(
        text = stringResource(text),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}

@Composable
private fun CameraPreview(
    lifecycleOwner: LifecycleOwner,
    onScanned: (String) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val currentOnScanned by rememberUpdatedState(onScanned)
    val previewView = remember { PreviewView(context) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val session = ScanSession(context, previewView, { failed = true }) { currentOnScanned(it) }
        session.bind(lifecycleOwner)
        onDispose { session.close() }
    }
    if (failed) {
        Explanation(R.string.camera_unavailable, SafetyNumberTags.CAMERA_FAILED, modifier)
        return
    }
    val description = stringResource(R.string.safety_number_scanner)
    Box(
        modifier =
        modifier
            .fillMaxWidth()
            .height(MsgrDimens.qrTileSize)
            .clip(RoundedCornerShape(MsgrDimens.qrTileCorner))
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }.testTag(SafetyNumberTags.SCANNER),
    ) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(MsgrDimens.qrTileSize))
    }
}

/**
 * One camera binding: preview plus a keep-only-latest analysis stream, each frame decoded by a QR-only ML Kit
 * scanner on a private single thread. [close] unbinds and releases everything.
 */
private class ScanSession(
    private val context: Context,
    private val previewView: PreviewView,
    private val onBindFailed: () -> Unit,
    private val onScanned: (String) -> Unit,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val scanner: BarcodeScanner =
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
    private val preview = Preview.Builder().build()
    private val analysis =
        ImageAnalysis
            .Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

    @Volatile
    private var closed = false
    private var provider: ProcessCameraProvider? = null

    fun bind(owner: LifecycleOwner) {
        preview.setSurfaceProvider(previewView.surfaceProvider)
        analysis.setAnalyzer(executor, ::analyze)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (closed) return@addListener
                val cameras = future.get()
                provider = cameras
                try {
                    cameras.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (
                    // detekt TooGenericExceptionCaught: CameraX reports a missing or busy camera as
                    // IllegalStateException or IllegalArgumentException; the digits still work, so it is logged.
                    @Suppress("TooGenericExceptionCaught") e: RuntimeException,
                ) {
                    MsgrLogger.error(TAG, "camera_bind_failed", e)
                    if (!closed) onBindFailed()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /**
     * Decodes one frame, never kept. The frame is closed only when ML Kit is done with it, so CameraX's
     * keep-only-latest strategy drops the frames that arrive meanwhile instead of queueing a decode for each.
     */
    @OptIn(ExperimentalGetImage::class)
    private fun analyze(frame: ImageProxy) {
        val media = frame.image
        if (closed || media == null) {
            frame.close()
            return
        }
        scanner
            .process(InputImage.fromMediaImage(media, frame.imageInfo.rotationDegrees))
            .addOnSuccessListener { codes ->
                val text = codes.firstNotNullOfOrNull { it.rawValue }
                if (text != null && !closed) onScanned(text)
            }.addOnFailureListener { MsgrLogger.warn(TAG, "scan_frame_failed") }
            .addOnCompleteListener { frame.close() }
    }

    fun close() {
        closed = true
        provider?.unbind(preview, analysis)
        analysis.clearAnalyzer()
        scanner.close()
        executor.shutdown()
    }

    private companion object {
        const val TAG = "msgr.safety"
    }
}

private fun Context.hasCameraPermission(): Boolean {
    val state = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
    return state == PackageManager.PERMISSION_GRANTED
}
