package app.msgr.android.ui.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.camera.Recording
import app.msgr.core.camera.RecordingController
import app.msgr.core.camera.RecordingTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One camera screen's video recording (MSGR-31.5-ANDROID): :core's [RecordingController] (start, the four stops, the
 * one-minute limit and the announcements on [clock]) driving the [session], and the finished clip sealed from the
 * recorder's temp file into the encrypted capture store, then [onCaptured] with its id (the review). A stop of any kind
 * keeps what was recorded; leaving the screen ([discard]) deletes it. Main thread only.
 */
internal class CameraRecordingFlow(
    private val scope: CoroutineScope,
    private val store: CaptureStore,
    private val session: CameraSession,
    private val clock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onCaptured: (String) -> Unit,
) {
    private val controller = RecordingController(clock)
    private var ticker: Job? = null
    private var audio = true
    private var discarded = false

    /** What the screen shows of the recording: null when none is running or finishing. */
    var ui by mutableStateOf<RecordingUi?>(null)
        private set

    /**
     * Stopped, until the recorder has finalized the file and the clip has been sealed: the shutter is off until the
     * review opens or the failure is shown.
     */
    var finishing by mutableStateOf(false)
        private set

    val recording: Boolean get() = controller.recording

    /** How the running recording was started; null when none runs. */
    val trigger: RecordingTrigger? get() = (controller.state as? Recording.Active)?.trigger

    /**
     * Starts recording ([trigger]) with sound only when [audio] (RECORD_AUDIO granted), the flash as a torch when
     * [torch]. [onFailed] runs when nothing usable was recorded. False while one is already running or finishing.
     */
    fun start(
        trigger: RecordingTrigger,
        audio: Boolean,
        torch: Boolean,
        onFailed: () -> Unit,
    ): Boolean {
        if (controller.recording || finishing) return false
        this.audio = audio
        val id = store.newId()
        val temp = store.videoTemp(id)
        controller.start(trigger, audio)
        publish()
        session.startRecording(temp, audio, torch) { saved -> finalized(id, temp, saved, onFailed) }
        ticker = scope.launch { tickUntilStopped() }
        return true
    }

    /** A Video-mode tap on the recording shutter. */
    fun tapStop() {
        if (controller.tapStop() != null) stopSession()
    }

    /** The Photo-mode hold was released. */
    fun release() {
        if (controller.release() != null) stopSession()
    }

    /** ON_STOP (incoming call, background, screen lock): stop and keep the clip; it opens in review. */
    fun onLifecycleStop() {
        if (controller.onLifecycleStop() != null) stopSession()
    }

    /** A lens flip: the persistent recording continues into the same file (the route rebinds the lens). */
    fun onFlip() {
        controller.onFlip()
    }

    /** The screen is leaving for good: a recording in progress is stopped and its clip deleted once finalized. */
    fun discard() {
        discarded = true
        ticker?.cancel()
        if (controller.tapStop() != null) session.stopRecording()
    }

    private suspend fun tickUntilStopped() {
        while (controller.recording) {
            delay(controller.untilNextTick() ?: return)
            if (controller.tick() != null) {
                stopSession()
                return
            }
            publish()
        }
    }

    private fun stopSession() {
        finishing = true
        ticker?.cancel()
        publish()
        session.stopRecording()
    }

    private fun publish() {
        val state = controller.state
        val elapsed =
            when (state) {
                is Recording.Active -> controller.elapsed()
                is Recording.Stopped -> state.elapsedMs.takeIf { finishing }
                Recording.Idle -> null
            }
        ui = elapsed?.let { RecordingUi(it, audio, controller.latest, trigger ?: RecordingTrigger.TAP) }
    }

    private fun finalized(
        id: String,
        temp: File,
        saved: Boolean,
        onFailed: () -> Unit,
    ) {
        // The recorder ended on its own (its size or duration limit, a camera error) while the controller still
        // records: it is over either way, and the shutter stays off until the seal ends, as for any other stop.
        controller.tapStop()
        ticker?.cancel()
        finishing = true
        ui = null
        if (discarded || !scope.isActive) {
            finishing = false
            Cleanup.scope.launch(io) { store.delete(id) }
            return
        }
        if (!saved) {
            finishing = false
            Cleanup.scope.launch(io) { store.delete(id) }
            onFailed()
            return
        }
        // Main.immediate: the review is opened from here, on the main thread (NavController's rule, as for photos).
        // `finishing` stays true through the seal, so the shutter starts nothing until the review or the failure.
        scope.launch(Dispatchers.Main.immediate) {
            try {
                withContext(io) { store.sealVideo(id, temp) }
                onCaptured(id)
            } catch (e: CancellationException) {
                Cleanup.scope.launch(io) { store.delete(id) }
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: a Keystore or I/O failure, or a clip over the 100 MiB cap, all end
                // the same way: the partial capture deleted and "could not be recorded" shown.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                MsgrLogger.error(LOG_TAG, "video_seal_failed", e)
                withContext(io) { store.delete(id) }
                onFailed()
            } finally {
                finishing = false
            }
        }
    }

    /** Deletes a discarded clip on a process-lived scope, so the screen leaving cannot cancel the unlink. */
    private object Cleanup {
        val scope = CoroutineScope(SupervisorJob())
    }

    private companion object {
        const val LOG_TAG = "msgr.camera"
    }
}
