package app.msgr.android.calls

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-8.2-ANDROID: MainActivity is the exported launcher, so its call extra is readable by any app on the device. Only
 * an intent carrying the per-process answer token (which only the app's own immutable notification PendingIntent holds)
 * may answer; anything else at most shows the call screen, where the user taps Answer.
 */
class CallLaunchTest {
    @Test
    fun `an answer extra without the token only shows the call, never answers it`() {
        val request = CallLaunch.fromExtra(CallLaunch.ACTION_ANSWER)

        assertEquals(CallRequest.Show, request, "request for an untrusted answer extra")
    }

    @Test
    fun `an answer extra with a wrong token only shows the call`() {
        val request = CallLaunch.fromExtra(CallLaunch.ACTION_ANSWER, "not-the-token")

        assertEquals(CallRequest.Show, request, "request for a forged answer token")
    }

    @Test
    fun `an answer extra with the app's own token answers`() {
        val request = CallLaunch.fromExtra(CallLaunch.ACTION_ANSWER, CallLaunch.answerToken)

        assertEquals(CallRequest.Answer, request, "request for the notification's own answer intent")
    }

    @Test
    fun `an answer intent replayed from Recents answers nothing, even with the app's own token`() {
        // The Answer PendingIntent can become a task's base intent; reopening that task from Recents re-delivers it
        // with FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY while the process (and its token) lives on.
        val request = CallLaunch.fromExtra(CallLaunch.ACTION_ANSWER, CallLaunch.answerToken, fromHistory = true)

        assertNull(request, "request for an answer intent replayed from history")
    }

    @Test
    fun `a show intent replayed from Recents opens nothing`() {
        val request = CallLaunch.fromExtra(CallLaunch.ACTION_SHOW, fromHistory = true)

        assertNull(request, "request for a show intent replayed from history")
    }

    @Test
    fun `the answer token is unguessable per process, not a constant`() {
        assertEquals(TOKEN_HEX_LENGTH, CallLaunch.answerToken.length, "token length")
    }

    @Test
    fun `show opens the call screen and an unknown value opens nothing`() {
        assertEquals(CallRequest.Show, CallLaunch.fromExtra(CallLaunch.ACTION_SHOW), "request for show")
        assertNull(CallLaunch.fromExtra("hangup"), "request for an unknown value")
        assertNull(CallLaunch.fromExtra(null), "request for no extra")
    }

    @Test
    fun `an answer left waiting when its call ends is dropped, so it cannot answer a later call`() {
        CallLaunch.request(CallRequest.Answer)

        CallLaunch.dropAnswer()

        assertNull(CallLaunch.request.value, "pending request after the answered call ended")
    }

    @Test
    fun `dropping a stale answer keeps any other request`() {
        val outgoing = CallRequest.Outgoing("peer-aci", video = false)
        CallLaunch.request(outgoing)

        CallLaunch.dropAnswer()

        assertEquals(outgoing, CallLaunch.request.value, "pending request after dropAnswer")
        CallLaunch.consume(outgoing)
    }

    private companion object {
        /** 32 random bytes as hex. */
        const val TOKEN_HEX_LENGTH = 64
    }
}
