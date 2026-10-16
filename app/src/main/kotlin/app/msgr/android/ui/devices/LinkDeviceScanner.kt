package app.msgr.android.ui.devices

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import app.msgr.android.ui.backups.PrimaryButton
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The link-code viewfinder (MSGR-7.2-ANDROID): a CameraX preview whose ImageAnalysis frames are decoded on device by
 * ZXing's QR reader (pure Java, already in the app for the username and safety-number QR codes), and the text of the
 * first code read goes to [onScanned] on the main thread. Frames are analysed and dropped — never stored, never sent.
 * The route depends only on [onScanned], so tests inject payloads without a camera.
 *
 * Asks for CAMERA at first use when it is not granted (the same runtime ask as the safety-number scan); refused, it
 * explains why the camera is needed and offers "Allow camera" and "Open Settings" ([LinkCameraExplanation],
 * MSGR-11.31). The grant is re-read on every resume of [lifecycleOwner], so allowing it in Settings and coming back
 * opens the camera; a camera that cannot be bound shows an error with "Try again", not a blank viewfinder.
 */
@Composable
fun LinkDeviceScanner(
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
        refused ->
            LinkCameraExplanation(
                problem = CameraProblem.Denied,
                onGrant = { launcher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = { context.openAppSettings() },
                modifier = modifier,
            )
        else -> Unit // the permission dialog is up
    }
}

/** Why the viewfinder is not showing (MSGR-11.31): the CAMERA grant was refused, or the camera could not be bound. */
enum class CameraProblem {
    Denied,
    Unavailable,
}

/**
 * The scanner's place when there is no viewfinder (MSGR-11.31): the reason, and a way out — for [CameraProblem.Denied]
 * "Allow camera" ([onGrant], the runtime ask again) and "Open Settings" ([onOpenSettings], the app's details page; the
 * grant is re-read on return), for [CameraProblem.Unavailable] "Try again" ([onRetry], a fresh bind). Pure, so a test
 * drives it without a camera.
 */
@Composable
fun LinkCameraExplanation(
    problem: CameraProblem,
    modifier: Modifier = Modifier,
    onGrant: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val (text, tag) =
        when (problem) {
            CameraProblem.Denied -> R.string.link_camera_rationale to LinkedDevicesTags.CAMERA_DENIED
            CameraProblem.Unavailable -> R.string.link_camera_unavailable to LinkedDevicesTags.CAMERA_FAILED
        }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Explanation(text, tag)
        when (problem) {
            CameraProblem.Denied -> {
                PrimaryButton(
                    label = stringResource(R.string.link_camera_allow),
                    enabled = true,
                    onClick = onGrant,
                    tag = LinkedDevicesTags.CAMERA_ALLOW,
                )
                SecondaryButton(
                    label = stringResource(R.string.link_camera_settings),
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().testTag(LinkedDevicesTags.CAMERA_SETTINGS),
                )
            }
            CameraProblem.Unavailable ->
                PrimaryButton(
                    label = stringResource(R.string.link_camera_retry),
                    enabled = true,
                    onClick = onRetry,
                    tag = LinkedDevicesTags.CAMERA_RETRY,
                )
        }
    }
}

@Composable
private fun Explanation(
    @StringRes text: Int,
    tag: String,
) {
    Text(
        text = stringResource(text),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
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
    // MSGR-11.31: "Try again" bumps the attempt, which closes the failed session and binds a fresh one.
    var attempt by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner, attempt) {
        val session = LinkScanSession(context, previewView, { failed = true }) { currentOnScanned(it) }
        session.bind(lifecycleOwner)
        onDispose { session.close() }
    }
    if (failed) {
        LinkCameraExplanation(
            problem = CameraProblem.Unavailable,
            onRetry = {
                failed = false
                attempt += 1
            },
            modifier = modifier,
        )
        return
    }
    val description = stringResource(R.string.link_scanner)
    Box(
        modifier =
        modifier
            .fillMaxWidth()
            .height(MsgrDimens.qrTileSize)
            .clip(RoundedCornerShape(MsgrDimens.qrTileCorner))
            .semantics { contentDescription = description }
            .testTag(LinkedDevicesTags.SCANNER),
    ) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(MsgrDimens.qrTileSize))
    }
}

/**
 * One camera binding: preview plus a keep-only-latest analysis stream; each frame's luminance (Y) plane is decoded by
 * ZXing's QR reader on a private single thread, and the frame is closed right after, so frames that arrive meanwhile
 * are dropped instead of queued. [close] unbinds and releases everything.
 */
private class LinkScanSession(
    private val context: Context,
    private val previewView: PreviewView,
    private val onBindFailed: () -> Unit,
    private val onScanned: (String) -> Unit,
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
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
                    // IllegalStateException or IllegalArgumentException; it is shown and logged as an event.
                    @Suppress("TooGenericExceptionCaught") e: RuntimeException,
                ) {
                    MsgrLogger.error(TAG, "camera_bind_failed", e)
                    if (!closed) onBindFailed()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /** Decodes one frame's Y plane, never kept; a frame without a code is the normal case and logs nothing. */
    private fun analyze(frame: ImageProxy) {
        frame.use {
            if (closed) return
            val text = decode(it) ?: return
            ContextCompat.getMainExecutor(context).execute { if (!closed) onScanned(text) }
        }
    }

    private fun decode(frame: ImageProxy): String? {
        val plane = frame.planes.firstOrNull() ?: return null
        val rowStride = plane.rowStride
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val luminance = ByteArray(rowStride * frame.height)
        buffer.get(luminance, 0, minOf(buffer.remaining(), luminance.size))
        val (width, height) = frame.width to frame.height
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            // NotFoundException (no code in this frame, the usual case), ChecksumException or FormatException.
            null
        } finally {
            reader.reset()
        }
    }

    fun close() {
        closed = true
        provider?.unbind(preview, analysis)
        analysis.clearAnalyzer()
        executor.shutdown()
    }

    private companion object {
        const val TAG = "msgr.devices"
    }
}

/** This app's system details page, where a refused CAMERA can be allowed; the scanner re-reads the grant on resume. */
private fun Context.openAppSettings() {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // A device without a Settings app: the rationale and "Allow camera" stay on screen.
        MsgrLogger.warn("msgr.devices", "camera_settings_unavailable")
    }
}

private fun Context.hasCameraPermission(): Boolean {
    val state = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
    return state == PackageManager.PERMISSION_GRANTED
}
