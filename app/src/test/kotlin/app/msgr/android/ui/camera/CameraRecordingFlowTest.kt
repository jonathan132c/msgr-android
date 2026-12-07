package app.msgr.android.ui.camera

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.attachments.CaptureStore
import app.msgr.core.camera.FlashMode
import app.msgr.core.camera.Lens
import app.msgr.core.camera.RecordingTrigger
import app.msgr.core.camera.ZoomRange
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * MSGR-31.5-ANDROID review nit: once a recording has stopped, the shutter stays off (`finishing`) until the clip has
 * been sealed AND the review or the failure has been reached — a tap during the seal starts no second recording.
 * The seal runs on a queued dispatcher the test drains, so "during the seal" is a state, not a timing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CameraRecordingFlowTest {
    private val io = QueuedDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val session = RecordingSession()
    private val captured = mutableListOf<String>()
    private var failed = 0
    private val flow =
        CameraRecordingFlow(scope, CaptureStore(RuntimeEnvironment.getApplication()), session, { 0L }, io) {
            captured += it
        }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theShutterStaysOffUntilTheSealHasEnded() {
        val first = flow.start(RecordingTrigger.TAP, audio = false, torch = false) { failed++ }
        assertTrue("first recording starts", first)
        flow.tapStop()
        session.finalize(saved = true)

        assertTrue("finishing while the clip is sealed", flow.finishing)
        assertFalse(
            "a second recording during the seal",
            flow.start(RecordingTrigger.TAP, audio = false, torch = false) { failed++ },
        )
        assertEquals("recordings started", 1, session.starts)

        settle()

        // No temp file was written, so the seal fails: the failure is shown, and only then is the shutter back.
        assertFalse("finishing after the seal ended", flow.finishing)
        assertEquals("failures shown", 1, failed)
        assertEquals("reviews opened", emptyList<String>(), captured)
    }

    @Test
    fun theShutterStaysOffWhenTheRecorderStopsItself() {
        // The recorder's own size or duration limit ends the clip while the controller still records: no stop went
        // through the flow, yet the shutter must stay off through the seal all the same.
        flow.start(RecordingTrigger.TAP, audio = false, torch = false) { failed++ }
        session.finalize(saved = true)

        assertTrue("finishing while the self-stopped clip is sealed", flow.finishing)
        assertFalse(
            "a second recording during the seal",
            flow.start(RecordingTrigger.TAP, audio = false, torch = false) { failed++ },
        )
        assertEquals("recordings started", 1, session.starts)

        settle()

        assertFalse("finishing after the seal ended", flow.finishing)
        assertEquals("failures shown", 1, failed)
    }

    @Test
    fun aRecordingThatSavedNothingEndsFinishingAtOnce() {
        flow.start(RecordingTrigger.TAP, audio = false, torch = false) { failed++ }
        flow.tapStop()
        session.finalize(saved = false)

        assertFalse("finishing after an unusable clip", flow.finishing)
        assertEquals("failures shown", 1, failed)
    }

    /** Runs the queued I/O and the main looper until neither has work left. */
    private fun settle() {
        repeat(MAX_ROUNDS) {
            if (!io.drain()) {
                shadowOf(Looper.getMainLooper()).idle()
                if (io.isEmpty) return
            }
        }
        error("work still queued after $MAX_ROUNDS rounds")
    }

    /** A dispatcher whose tasks run only when the test drains it. */
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        val isEmpty get() = queue.isEmpty()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            queue += block
        }

        /** Runs every queued task; true when there were any. */
        fun drain(): Boolean {
            val ran = queue.isNotEmpty()
            while (queue.isNotEmpty()) queue.removeFirst().run()
            return ran
        }
    }

    /** A camera that records nothing: the test decides when, and how, the recording finalizes. */
    private class RecordingSession : CameraSession {
        var starts = 0
        private var done: ((Boolean) -> Unit)? = null

        override fun previewView(): View? = null

        override fun bind(
            owner: LifecycleOwner,
            lens: Lens,
            onBound: (ZoomRange) -> Unit,
            onFailed: () -> Unit,
        ) = Unit

        override fun setZoomRatio(ratio: Float) = Unit

        override fun focus(
            x: Float,
            y: Float,
            lock: Boolean,
        ) = Unit

        override suspend fun takePhoto(
            flash: FlashMode,
            screen: ScreenFlashLight,
        ): ByteArray = error("no photo in this test")

        override fun startRecording(
            output: File,
            audio: Boolean,
            torch: Boolean,
            onFinalized: (Boolean) -> Unit,
        ) {
            starts++
            done = onFinalized
        }

        override fun stopRecording() = Unit

        override fun unbind() = Unit

        override fun setQrListener(listener: ((String) -> Unit)?) = Unit

        fun finalize(saved: Boolean) {
            val callback = checkNotNull(done) { "no recording to finalize" }
            done = null
            callback(saved)
        }
    }

    private companion object {
        const val MAX_ROUNDS = 10
    }
}
