package app.msgr.android.ui.camera

import android.content.Context
import android.os.SystemClock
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

    // Touched only on the analysis thread (CameraX runs one analyze at a time).
    private val pace = QrAnalysisPace()

    private fun analyze(frame: ImageProxy) {
        frame.use {
            val target = listener
            if (target == null || !pace.due(SystemClock.uptimeMillis())) return
            val text = decoder.decode(it)
            pace.decoded(SystemClock.uptimeMillis(), found = text != null)
            if (text != null) ContextCompat.getMainExecutor(context).execute { if (listener === target) target(text) }
        }
    }

    private companion object {
        const val TAG = "msgr.camera"
    }
}

/**
 * How often the camera's frames are QR-decoded (MSGR-31.13-ANDROID): at most one full decode per [EVERY_MS], and none
 * for [AFTER_FOUND_MS] after a decode that found a code — a code held in view decodes to the same text every frame and
 * the chip already shows it — so the shared worker the analysis runs on is not kept busy for the whole camera session.
 * Pure (times in ms on one monotonic clock); one caller thread.
 */
internal class QrAnalysisPace {
    private var nextAt = Long.MIN_VALUE

    /** Whether a frame arriving at [now] is decoded. */
    fun due(now: Long): Boolean = now >= nextAt

    /** A decode ended at [now]; [found] when it read a code. */
    fun decoded(
        now: Long,
        found: Boolean,
    ) {
        nextAt = now + if (found) AFTER_FOUND_MS else EVERY_MS
    }

    companion object {
        /** The gap between two decodes while no code is in view: up to ten a second, well inside the 1 s chip. */
        const val EVERY_MS = 100L

        /** The pause after a decode that found a code. */
        const val AFTER_FOUND_MS = 500L
    }
}
