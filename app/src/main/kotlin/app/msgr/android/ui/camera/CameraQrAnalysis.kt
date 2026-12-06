package app.msgr.android.ui.camera

import android.content.Context
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.log.MsgrLogger
import java.util.concurrent.Executor

/**
 * The chat-list camera's QR detection (MSGR-31.13-ANDROID): a CameraX ImageAnalysis that keeps only the latest frame,
 * decodes its Y plane with the shared [QrFrameDecoder] on [thread] and hands the text to [listener] on the main thread.
 * Each frame is closed right after, so frames that arrive meanwhile are dropped, never queued; nothing is stored or
 * sent, and nothing about a frame or its text is logged. With no listener a frame is closed unread.
 */
internal class CameraQrAnalysis(
    private val context: Context,
    thread: Executor,
) {
    private val decoder = QrFrameDecoder()

    /** Who gets each decoded text; null while the camera is not looking for codes. */
    @Volatile
    var listener: ((String) -> Unit)? = null

    val useCase: ImageAnalysis =
        ImageAnalysis
            .Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { it.setAnalyzer(thread, ::analyze) }

    /**
     * Binds [preview] and [capture] with the analysis. Preview + ImageCapture + ImageAnalysis is a combination CameraX
     * guarantees on every device; if a camera still refuses it, the photo camera binds without QR detection rather than
     * not at all — taking a photo never depends on the analysis.
     */
    fun bindWith(
        cameras: ProcessCameraProvider,
        owner: LifecycleOwner,
        selector: CameraSelector,
        preview: Preview,
        capture: ImageCapture,
    ): Camera = try {
        cameras.bindToLifecycle(owner, selector, preview, capture, useCase)
    } catch (e: IllegalArgumentException) {
        MsgrLogger.error(TAG, "qr_analysis_unavailable", e)
        cameras.unbind(useCase)
        cameras.bindToLifecycle(owner, selector, preview, capture)
    }

    private fun analyze(frame: ImageProxy) {
        frame.use {
            val target = listener ?: return
            val text = decoder.decode(it) ?: return
            ContextCompat.getMainExecutor(context).execute { if (listener === target) target(text) }
        }
    }

    private companion object {
        const val TAG = "msgr.camera"
    }
}
