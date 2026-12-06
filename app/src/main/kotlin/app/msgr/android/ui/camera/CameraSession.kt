package app.msgr.android.ui.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.view.View
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.contacts.openAppSettings
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.JpegOrientation
import app.msgr.core.camera.Lens
import app.msgr.core.camera.LowLight
import app.msgr.core.camera.ScreenFlash
import app.msgr.core.camera.ZoomRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The front lens's white screen flash, drawn by the camera screen (MSGR-31.3-ANDROID). Main thread only.
 */
interface ScreenFlashLight {
    /** Shows the white screen at full brightness and returns once a white frame has been drawn. */
    suspend fun on()

    /** Removes the white screen; nothing when it is not shown. */
    fun off()
}

/**
 * What the camera screen needs from a camera (MSGR-31.3-ANDROID): bind a lens, show its preview, zoom, meter a point,
 * take one photo into memory and (MSGR-31.5-ANDROID) record a video. Production is [CameraXSession] (Preview +
 * ImageCapture + VideoCapture); instrumented tests set [CameraSessions.factory] to a fake that reports a scripted zoom
 * range, returns a fixture JPEG and writes a fixture clip, so no real camera decides an outcome. Main-thread use, like
 * CameraX's own controls.
 */
interface CameraSession {
    /** The preview to draw, or null when the session draws none (a test fake). */
    fun previewView(): View?

    /** Binds [lens] to [owner]'s lifecycle; [onBound] gets its zoom range, [onFailed] a camera that would not bind. */
    fun bind(
        owner: LifecycleOwner,
        lens: Lens,
        onBound: (ZoomRange) -> Unit,
        onFailed: () -> Unit,
    )

    /** Sets the bound lens's zoom ratio (already clamped to its range). */
    fun setZoomRatio(ratio: Float)

    /** Runs focus and exposure metering at ([x], [y]) in preview pixels; [lock] keeps it until the next call. */
    fun focus(
        x: Float,
        y: Float,
        lock: Boolean,
    )

    /**
     * Takes one photo on the bound lens with [flash] and returns its JPEG, held only in memory; throws when the capture
     * fails. The front lens has no flash unit: when [app.msgr.core.camera.ScreenFlash.fires] (On, or Auto in low light
     * as the camera meters it) the photo is taken under [screen], turned on before the capture and off after it.
     */
    suspend fun takePhoto(
        flash: FlashMode,
        screen: ScreenFlashLight,
    ): ByteArray

    /**
     * Starts recording video into [output] (MSGR-31.5-ANDROID): with sound only when [audio] (the RECORD_AUDIO grant),
     * the rear lens's flash as a [torch] while it records. A rebind of another lens (a flip) continues the SAME
     * recording into the same file. [onFinalized] runs once on the main thread when the file is complete: true when
     * it holds a usable clip (also after a stop forced by the app leaving the foreground), false when nothing was
     * recorded.
     */
    fun startRecording(
        output: File,
        audio: Boolean,
        torch: Boolean,
        onFinalized: (Boolean) -> Unit,
    )

    /** Stops the recording; [startRecording]'s callback follows once the file is finalized. Nothing when idle. */
    fun stopRecording()

    /** Releases the camera; a recording in progress is NOT stopped (a flip rebinds into it). */
    fun unbind()

    /**
     * MSGR-31.13-ANDROID: hands [listener] the text of every QR code the bound lens's frames show, on the main thread;
     * null stops it. Frames are decoded on the device and dropped — never stored, never sent. Analysis runs beside the
     * preview and the photo use case and never gates a capture.
     */
    fun setQrListener(listener: ((String) -> Unit)?)
}

/** Where the camera route gets its session: CameraX in production, a fake in instrumented tests. */
object CameraSessions {
    /** The production camera. */
    val system: (Context) -> CameraSession = { CameraXSession(it) }

    /** Replaced only by instrumented tests (a fake with a fixture photo and a scripted zoom range). */
    @Volatile
    var factory: (Context) -> CameraSession = system
}

/**
 * The CAMERA permission check every camera path reads. Only instrumented tests replace [check]: a runtime grant cannot
 * be revoked in-process (revoking kills the app), so the denied path needs it — the CallPermissions pattern.
 */
object CameraPermission {
    val system: (Context) -> Boolean = { context ->
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    @Volatile
    var check: (Context) -> Boolean = system

    /** The app's system details page: what [openSettings] does outside tests. */
    val systemSettings: (Context) -> Unit = ::openAppSettings

    /** Opens the app's system details page (Open Settings); tests record the call instead of leaving the app. */
    @Volatile
    var openSettings: (Context) -> Unit = systemSettings
}

/** The system's RequestPermission for CAMERA, whose "already granted" shortcut reads [CameraPermission.check]. */
internal class RequestCameraPermission : ActivityResultContract<Unit, Boolean>() {
    private val system = ActivityResultContracts.RequestPermission()

    override fun createIntent(
        context: Context,
        input: Unit,
    ): Intent = system.createIntent(context, Manifest.permission.CAMERA)

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): Boolean = system.parseResult(resultCode, intent)

    override fun getSynchronousResult(
        context: Context,
        input: Unit,
    ): SynchronousResult<Boolean>? = if (CameraPermission.check(context)) SynchronousResult(true) else null
}

/**
 * CameraX Preview + ImageCapture on one lens. The photo is taken in memory (OnImageCapturedCallback, never CameraX's
 * file saver, which stages a plaintext temp file in cacheDir even for an OutputStream) and handed back as bytes for the
 * encrypted capture file, so no plaintext JPEG touches disk; the camera's EXIF block is replaced by an Orientation-only
 * one ([JpegOrientation]), so no location is attached. The front lens's flash is CameraX's FLASH_MODE_SCREEN over the
 * screen's [ScreenFlashLight], and its Auto reads the preview's own exposure ([LowLight]). A camera that cannot be
 * bound is logged as an event and reported, never shown as a black viewfinder. Video (MSGR-31.5-ANDROID) is
 * [CameraVideo]'s persistent recording, bound beside the photo use cases. MSGR-31.13-ANDROID adds
 * [CameraQrAnalysis]'s keep-only-latest ImageAnalysis, bound and unbound with the others (so a flip keeps it).
 */
// detekt TooManyFunctions: it IS the CameraSession seam (nine members, MSGR-31.13 added the QR listener) plus its
// private CameraX helpers.
@Suppress("TooManyFunctions")
internal class CameraXSession(
    private val context: Context,
    // The in-memory capture's bytes are copied and re-tagged off the main thread.
    private val io: Executor = Dispatchers.IO.asExecutor(),
    // MSGR-31.13-ANDROID: one frame at a time is QR-decoded off the main thread (the decoder is not thread-safe).
    analysisThread: Executor = Dispatchers.Default.limitedParallelism(1).asExecutor(),
) : CameraSession {
    // COMPATIBLE draws through a TextureView in the window, so FLAG_SECURE covers the preview like the rest of it.
    private val view =
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }

    // The latest preview frame's metering: low light for the front lens's Flash Auto. Written on the camera thread.
    @Volatile
    private var lowLight = false
    private val preview = meteredPreview()
    private val capture =
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val video = CameraVideo(context)

    // False when this device cannot bind VideoCapture beside Preview + ImageCapture: photos still work.
    private var videoBound = false
    private val analysis = CameraQrAnalysis(context, analysisThread)
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var bound: Lens? = null
    private var closed = false

    override fun previewView(): View = view

    override fun bind(
        owner: LifecycleOwner,
        lens: Lens,
        onBound: (ZoomRange) -> Unit,
        onFailed: () -> Unit,
    ) {
        closed = false
        preview.setSurfaceProvider(view.surfaceProvider)
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (closed) return@addListener
                val cameras = future.get()
                provider = cameras
                try {
                    cameras.unbind(preview, capture, video.useCase, analysis.useCase)
                    bound = null
                    lowLight = false
                    val opened = bindUseCases(cameras, owner, lens)
                    camera = opened
                    bound = lens
                    // A flip mid-recording: the persistent recording continues on this lens; the torch follows it.
                    video.applyTorch(opened, lens)
                    val zoom = opened.cameraInfo.zoomState.value
                    onBound(ZoomRange(zoom?.minZoomRatio ?: 1f, zoom?.maxZoomRatio ?: 1f))
                } catch (
                    // detekt TooGenericExceptionCaught: CameraX reports a missing or busy camera as
                    // IllegalStateException or IllegalArgumentException; it is shown and logged as an event.
                    @Suppress("TooGenericExceptionCaught") e: RuntimeException,
                ) {
                    MsgrLogger.error(TAG, "camera_bind_failed", e)
                    if (!closed) onFailed()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    /**
     * Preview + ImageCapture + VideoCapture + the QR ImageAnalysis (MSGR-31.13-ANDROID) on [lens]. A device that
     * refuses the four together (an unsupported stream combination, IllegalArgumentException) drops the QR analysis
     * first and binds the video trio; one that refuses that too binds the photo pair with the QR analysis when it can
     * ([CameraQrAnalysis.bindWith], which falls back to the pair alone), and a recording then fails visibly.
     */
    private fun bindUseCases(
        cameras: ProcessCameraProvider,
        owner: LifecycleOwner,
        lens: Lens,
    ): Camera {
        val selector = lens.selector()
        return try {
            cameras.bindToLifecycle(owner, selector, preview, capture, video.useCase, analysis.useCase)
                .also { videoBound = true }
        } catch (all: IllegalArgumentException) {
            MsgrLogger.error(TAG, "qr_analysis_unavailable", all)
            cameras.unbind(analysis.useCase)
            try {
                cameras.bindToLifecycle(owner, selector, preview, capture, video.useCase).also { videoBound = true }
            } catch (trio: IllegalArgumentException) {
                MsgrLogger.error(TAG, "camera_video_bind_failed", trio)
                cameras.unbind(video.useCase)
                videoBound = false
                analysis.bindWith(cameras, owner, selector, preview, capture)
            }
        }
    }

    override fun setZoomRatio(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio)
    }

    override fun startRecording(
        output: File,
        audio: Boolean,
        torch: Boolean,
        onFinalized: (Boolean) -> Unit,
    ) {
        if (!videoBound || bound == null) {
            onFinalized(false)
            return
        }
        video.start(output, audio, torch, onFinalized)
        video.applyTorch(camera, bound)
    }

    override fun stopRecording() = video.stop(camera)

    override fun focus(
        x: Float,
        y: Float,
        lock: Boolean,
    ) {
        val control = camera?.cameraControl ?: return
        val point = view.meteringPointFactory.createPoint(x, y)
        val action =
            FocusMeteringAction.Builder(point).apply {
                if (lock) disableAutoCancel() else setAutoCancelDuration(AUTO_CANCEL_S, TimeUnit.SECONDS)
            }.build()
        control.startFocusAndMetering(action)
    }

    override suspend fun takePhoto(
        flash: FlashMode,
        screen: ScreenFlashLight,
    ): ByteArray {
        val lens = bound ?: throw IOException("no camera bound")
        if (lens == Lens.FRONT) {
            if (ScreenFlash.fires(lens, flash, lowLight)) {
                // CameraX calls apply() and waits for its completion before the precapture and the capture, so the
                // white frame is on screen while the exposure is metered and the photo taken; clear() follows it.
                capture.screenFlash = ScreenLight(screen)
                capture.flashMode = ImageCapture.FLASH_MODE_SCREEN
            } else {
                capture.flashMode = ImageCapture.FLASH_MODE_OFF
            }
        } else {
            capture.flashMode =
                when (flash) {
                    FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
                    FlashMode.ON -> ImageCapture.FLASH_MODE_ON
                    FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
                }
        }
        try {
            return captureJpeg()
        } finally {
            screen.off()
        }
    }

    private suspend fun captureJpeg(): ByteArray = suspendCancellableCoroutine { done ->
        capture.takePicture(
            io,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val jpeg =
                        try {
                            image.use { it.taggedJpeg() }
                        } catch (e: IOException) {
                            if (done.isActive) done.resumeWithException(e)
                            return
                        }
                    if (done.isActive) done.resume(jpeg)
                }

                override fun onError(exception: ImageCaptureException) {
                    if (done.isActive) done.resumeWithException(exception)
                }
            },
        )
    }

    override fun unbind() {
        closed = true
        // A persistent recording outlives its use case's unbind; the route stops it before leaving for good.
        provider?.unbind(preview, capture, video.useCase, analysis.useCase)
        camera = null
        bound = null
    }

    override fun setQrListener(listener: ((String) -> Unit)?) {
        analysis.listener = listener
    }

    /** The front lens's screen flash as CameraX drives it: [apply] lights [light], then reports it drawn. */
    private inner class ScreenLight(
        private val light: ScreenFlashLight,
    ) : ImageCapture.ScreenFlash {
        override fun apply(
            expirationTimeMillis: Long,
            screenFlashListener: ImageCapture.ScreenFlashListener,
        ) {
            main.launch {
                // Bounded by CameraX's own deadline (System.currentTimeMillis base): past it CameraX captures anyway.
                withTimeoutOrNull(expirationTimeMillis - System.currentTimeMillis()) { light.on() }
                screenFlashListener.onCompleted()
            }
        }

        override fun clear() {
            main.launch { light.off() }
        }
    }

    /** A preview whose every frame's exposure updates [lowLight] (Camera2 interop: ISO, exposure time, aperture). */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun meteredPreview(): Preview {
        val builder = Preview.Builder()
        Camera2Interop.Extender(builder).setSessionCaptureCallback(
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    lowLight =
                        LowLight.of(
                            iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                            exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                            aperture = result.get(CaptureResult.LENS_APERTURE),
                        )
                }
            },
        )
        return builder.build()
    }

    /** The capture's JPEG bytes, re-tagged with its rotation; IOException for any other format. */
    private fun ImageProxy.taggedJpeg(): ByteArray {
        if (format != ImageFormat.JPEG) throw IOException("capture format $format is not JPEG")
        val buffer = planes[0].buffer.duplicate().apply { rewind() }
        val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return JpegOrientation.tagged(bytes, imageInfo.rotationDegrees)
    }

    private fun Lens.selector(): CameraSelector = when (this) {
        Lens.REAR -> CameraSelector.DEFAULT_BACK_CAMERA
        Lens.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
    }

    private companion object {
        const val TAG = "msgr.camera"
        const val AUTO_CANCEL_S = 3L
    }
}
