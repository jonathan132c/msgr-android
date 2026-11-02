package app.msgr.android.calls

import app.msgr.core.calls.CallSnapshot
import app.msgr.core.calls.CallState
import app.msgr.core.calls.TransitionReason
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-8.9-ANDROID: the ringback plays only while this device's own offer waits for an answer. */
class RingbackRuleTest {
    private fun call(
        state: CallState,
        outgoing: Boolean = true,
        video: Boolean = false,
        endReason: TransitionReason? = null,
    ) = CallSnapshot(state, PEER, "call-1", video, outgoing, startedAt = 1L, endReason = endReason)

    @Test
    fun `an outgoing voice or video call that is ringing plays the ringback`() {
        listOf(false, true).forEach { video ->
            val snapshot = call(CallState.OutgoingRinging, video = video)
            assertTrue(RingbackRule.plays(snapshot), "plays for $snapshot")
        }
    }

    @Test
    fun `an incoming ringing call never plays the ringback`() {
        val snapshot = call(CallState.IncomingRinging, outgoing = false)

        assertFalse(RingbackRule.plays(snapshot), "plays for $snapshot")
    }

    @Test
    fun `a connected call never plays the ringback, so an answer cannot restart it`() {
        val snapshot = call(CallState.Connected).copy(connectedAt = 2L)

        assertFalse(RingbackRule.plays(snapshot), "plays for $snapshot")
    }

    @Test
    fun `every end of the waiting state stops the ringback`() {
        listOf(
            TransitionReason.RemoteHangup,
            TransitionReason.RemoteBusy,
            TransitionReason.Timeout,
            TransitionReason.LocalHangup,
            TransitionReason.Failed,
        ).forEach { reason ->
            val snapshot = call(CallState.Ended, endReason = reason)
            assertFalse(RingbackRule.plays(snapshot), "plays for $snapshot")
        }
    }

    @Test
    fun `no call plays nothing`() {
        val snapshot = CallSnapshot()

        assertFalse(RingbackRule.plays(snapshot), "plays for $snapshot")
    }

    private companion object {
        const val PEER = "00000000-0000-4000-8000-0000000000b0"
    }
}
