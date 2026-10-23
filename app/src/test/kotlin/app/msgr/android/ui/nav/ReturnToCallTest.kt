package app.msgr.android.ui.nav

import app.msgr.core.calls.CallSnapshot
import app.msgr.core.calls.CallState
import app.msgr.core.calls.TransitionReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-8.7-ANDROID: when the shell shows the return-to-call banner — the pure rule under ReturnToCallBanner. */
class ReturnToCallTest {
    private fun call(state: CallState) = CallSnapshot(state = state, peerAci = "peer", callId = "c", startedAt = 1L)

    @Test
    fun `the banner shows on every shell route while a call rings or lasts`() {
        val routes = listOf(MsgrRoutes.CHATS, MsgrRoutes.CALLS, MsgrRoutes.SETTINGS, MsgrRoutes.CONVERSATION, null)
        listOf(CallState.OutgoingRinging, CallState.IncomingRinging, CallState.Connected).forEach { state ->
            routes.forEach { route ->
                assertEquals(true, returnToCallVisible(call(state), route), "$state on $route")
            }
        }
    }

    @Test
    fun `the banner never shows on the call screen itself`() {
        assertEquals(false, returnToCallVisible(call(CallState.Connected), MsgrRoutes.CALL), "connected, on the call")
    }

    @Test
    fun `the banner is gone once no call is in progress, whatever ended it`() {
        assertEquals(false, returnToCallVisible(CallSnapshot(), MsgrRoutes.CHATS), "idle")
        val reasons = listOf(TransitionReason.Timeout, TransitionReason.LocalHangup, TransitionReason.RemoteHangup)
        reasons.forEach { reason ->
            val ended = call(CallState.Ended).copy(endReason = reason)
            assertEquals(false, returnToCallVisible(ended, MsgrRoutes.CHATS), "ended by $reason")
        }
    }
}
