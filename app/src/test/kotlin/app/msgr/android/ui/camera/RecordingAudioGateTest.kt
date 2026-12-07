package app.msgr.android.ui.camera

import android.content.Context
import app.msgr.android.R
import app.msgr.core.camera.Recording
import app.msgr.core.camera.RecordingController
import app.msgr.core.camera.RecordingTrigger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito

/**
 * MSGR-31.5-ANDROID AC4: with RECORD_AUDIO denied (the [MicPermission] seam answering false), a recording's pending
 * request never gets withAudioEnabled, the controller records without audio and the status line selects "Recording
 * without sound"; granted is the boundary — audio applied once, no extra status words.
 */
class RecordingAudioGateTest {
    /** Stands in for CameraX's PendingRecording: counts withAudioEnabled. */
    private class RecordingPending(
        val audioEnabled: Int = 0,
    ) {
        fun withAudioEnabled(): RecordingPending = RecordingPending(audioEnabled + 1)
    }

    @AfterEach
    fun restore() {
        MicPermission.check = MicPermission.system
    }

    @Test
    fun `denied RECORD_AUDIO never enables audio and the status line says Recording without sound`() {
        MicPermission.check = { false }
        val granted = MicPermission.check.invoke(UNUSED_CONTEXT)

        val pending = RecordingAudio.gate(RecordingPending(), granted) { it.withAudioEnabled() }
        val controller = RecordingController { 0L }
        controller.start(RecordingTrigger.TAP, audio = granted)

        assertEquals(0, pending.audioEnabled, "withAudioEnabled calls")
        assertEquals(false, (controller.state as Recording.Active).audio, "recording audio")
        assertEquals(R.string.camera_recording_no_sound, RecordingAudio.statusLine(granted), "status line")
    }

    @Test
    fun `granted RECORD_AUDIO enables audio once and adds no status words`() {
        MicPermission.check = { true }
        val granted = MicPermission.check.invoke(UNUSED_CONTEXT)

        val pending = RecordingAudio.gate(RecordingPending(), granted) { it.withAudioEnabled() }

        assertEquals(1, pending.audioEnabled, "withAudioEnabled calls")
        assertNull(RecordingAudio.statusLine(granted), "status line")
    }

    private companion object {
        // The seam's lambdas above ignore their context; the production check reads the real grant.
        val UNUSED_CONTEXT: Context = Mockito.mock(Context::class.java)
    }
}
