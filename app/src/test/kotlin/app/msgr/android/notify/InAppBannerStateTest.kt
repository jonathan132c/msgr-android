package app.msgr.android.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-19.1-ANDROID on a pinned clock: at most one banner, a same-conversation message updates it in place (count,
 * latest text, life restarted), another conversation replaces it, it expires 4 s after it was last shown or updated, a
 * held press pauses that life until release, and the open conversation or a call screen removes it.
 */
class InAppBannerStateTest {
    private var now = 0L
    private val state = InAppBannerState { now }

    private fun arrival(
        conversationId: String,
        title: String,
        text: String?,
    ) = BannerArrival(conversationId, title, peerAci = null, isGroup = false, muted = false, mentionsSelf = false, text)

    private fun mara(text: String = "coffee at 4?") = arrival(MARA, "Mara Okafor", text)

    private fun dad(text: String = "call when you can") = arrival(DAD, "Dad", text)

    @Test
    fun `a second message from the same chat updates the one banner in place`() {
        assertTrue(state.offer(mara("first"), locked = false), "first offer")
        now = 1_000
        state.offer(mara("second"), locked = false)

        val shown = checkNotNull(state.banner.value) { "no banner after the second message" }
        assertEquals(MARA, shown.conversationId, "conversation")
        assertEquals(2, shown.count, "count")
        assertEquals(BannerBody.Grouped(2, "second"), shown.body, "body")
    }

    @Test
    fun `a reaction over a grouped banner keeps its message count and shows as the latest text`() {
        state.offer(mara("first"), locked = false)
        state.offer(mara("second"), locked = false)
        assertEquals(BannerBody.Grouped(2, "second"), state.banner.value?.body, "body before the reaction")

        state.offer(mara("Mara Okafor liked your comment"), locked = false, message = false)

        val afterReaction = state.banner.value
        assertEquals(2, afterReaction?.count, "count after the reaction")
        assertEquals(BannerBody.Grouped(2, "Mara Okafor liked your comment"), afterReaction?.body, "reaction body")
    }

    // MSGR-11.203-ANDROID: before, the reaction zeroed the count and the next message read 1.
    @Test
    fun `a message after a reaction over a grouped banner counts every message`() {
        state.offer(mara("first"), locked = false)
        state.offer(mara("second"), locked = false)
        state.offer(mara("Mara Okafor liked your comment"), locked = false, message = false)

        state.offer(mara("see you"), locked = false)

        val count = state.banner.value?.count
        assertEquals(3, count, "count after the next message: $count")
        assertEquals(BannerBody.Grouped(3, "see you"), state.banner.value?.body, "body after the next message")
    }

    @Test
    fun `a reaction with no banner showing, or from another chat, starts at count 0`() {
        state.offer(mara("Mara Okafor liked your comment"), locked = false, message = false)
        assertEquals(0, state.banner.value?.count, "a reaction alone")
        assertEquals(BannerBody.Single("Mara Okafor liked your comment"), state.banner.value?.body, "alone body")

        state.offer(dad(), locked = false)
        state.offer(dad(), locked = false)
        state.offer(mara("Mara Okafor liked your photo"), locked = false, message = false)

        val shown = state.banner.value
        assertEquals(MARA, shown?.conversationId, "the other chat's reaction replaced the banner")
        assertEquals(0, shown?.count, "count after another chat's reaction")
        state.offer(mara("hi"), locked = false)
        assertEquals(1, state.banner.value?.count, "a message after a reaction alone")
    }

    @Test
    fun `a message from another chat replaces it, count reset`() {
        state.offer(mara(), locked = false)
        state.offer(mara(), locked = false)

        state.offer(dad(), locked = false)

        val shown = state.banner.value
        assertEquals(DAD, shown?.conversationId, "conversation")
        assertEquals("Dad", shown?.title, "title")
        assertEquals(1, shown?.count, "count")
    }

    @Test
    fun `it expires 4 s after it was shown, not a millisecond early`() {
        state.offer(mara(), locked = false)

        now = 3_999
        assertFalse(state.expire(), "expired at 3,999 ms")
        assertNotNull(state.banner.value, "banner at 3,999 ms")
        now = 4_000
        assertTrue(state.expire(), "expired at 4,000 ms")
        assertNull(state.banner.value, "banner at 4,000 ms")
    }

    @Test
    fun `an update restarts the life`() {
        state.offer(mara(), locked = false)
        now = 3_000
        state.offer(mara(), locked = false)

        now = 6_999
        assertFalse(state.expire(), "expired 3,999 ms after the update")
        now = 7_000
        assertTrue(state.expire(), "expired 4,000 ms after the update")
    }

    @Test
    fun `a press held across the 4 s mark keeps it until release, then the rest of its life runs`() {
        state.offer(mara(), locked = false)
        now = 1_000
        state.hold()

        now = 9_000
        assertFalse(state.expire(), "expired while held")
        assertEquals(3_000, state.remainingMs(), "remaining while held")
        state.release()
        now = 11_999
        assertFalse(state.expire(), "expired 2,999 ms after release")
        now = 12_000
        assertTrue(state.expire(), "expired 3,000 ms after release")
    }

    @Test
    fun `dismiss and open remove it at once, and open names the conversation`() {
        state.offer(mara(), locked = false)
        state.dismiss()
        assertNull(state.banner.value, "after dismiss")

        state.offer(dad(), locked = false)
        assertEquals(DAD, state.open(), "opened conversation")
        assertNull(state.banner.value, "after open")
        assertNull(state.open(), "open with no banner")
    }

    @Test
    fun `a refused offer shows nothing and keeps the banner already showing`() {
        state.offer(mara(), locked = false)
        state.onScreen(BannerScreen(topConversationId = DAD))

        assertFalse(state.offer(dad(), locked = false), "Dad's message while Dad's chat is open")
        assertEquals(MARA, state.banner.value?.conversationId, "banner kept")
        assertFalse(state.offer(arrival(OTHER, "Jonas", "hi"), locked = true), "offer while locked")
        assertEquals(1, state.banner.value?.count, "count unchanged")
    }

    @Test
    fun `opening the banner's conversation or a call removes it`() {
        state.offer(mara(), locked = false)
        state.onScreen(BannerScreen(topConversationId = MARA))
        assertNull(state.banner.value, "Mara's chat opened")

        state.onScreen(BannerScreen())
        state.offer(dad(), locked = false)
        state.onScreen(BannerScreen(callShowing = true))
        assertNull(state.banner.value, "call screen")
    }

    private companion object {
        const val MARA = "c-mara"
        const val DAD = "c-dad"
        const val OTHER = "c-other"
    }
}
