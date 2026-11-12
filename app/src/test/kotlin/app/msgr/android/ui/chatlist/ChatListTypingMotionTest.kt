package app.msgr.android.ui.chatlist

import app.msgr.android.ui.theme.CHAT_LIST_TYPING_CREST_ALPHA
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_REST_ALPHA
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_STATIC_ALPHA
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The chat-list typing dots' motion math (MSGR-22.1-ANDROID AC4/AC6, pure half) against the ChatListTyping artboard's
 * typing-bounce keyframe: dot 1 crests at 0 ms, dot 2 at 150 ms, dot 3 at 300 ms, each every 1.2 s, eased in and out,
 * 50 % -> 100 % opacity; with motion removed the dots are static at 90 %.
 */
class ChatListTypingMotionTest {
    private fun highest(timeMs: Long): Int = (0 until ChatListTypingMotion.DOTS).maxBy {
        ChatListTypingMotion.lift(timeMs, it)
    }

    @Test
    fun `at 0, 150 and 300 ms dot 1, dot 2 and dot 3 are at their crest, in that order`() {
        listOf(0L, 150L, 300L).forEachIndexed { dot, time ->
            assertEquals(1f, ChatListTypingMotion.lift(time, dot), 1e-6f, "dot $dot lift at $time ms")
            assertEquals(dot, highest(time), "highest dot at $time ms")
        }
    }

    @Test
    fun `each dot's crest is its own within one cycle, 150 ms apart`() {
        val crests =
            (0 until ChatListTypingMotion.DOTS).map { dot ->
                (0L until 1_200L).maxBy { ChatListTypingMotion.lift(it, dot) }
            }
        assertEquals(listOf(0L, 150L, 300L), crests, "crest times per dot")
    }

    @Test
    fun `the cycle repeats every 1200 ms for every dot`() {
        (0 until ChatListTypingMotion.DOTS).forEach { dot ->
            (0L until 1_200L step 10L).forEach { t ->
                assertEquals(
                    ChatListTypingMotion.lift(t, dot),
                    ChatListTypingMotion.lift(t + 1_200L, dot),
                    "dot $dot at $t vs ${t + 1_200} ms",
                )
            }
        }
    }

    @Test
    fun `a dot eases down for 360 ms after its crest, then rests until its next rise`() {
        // Dot 1: crest at 0, back at rest by 360 ms (60 % - 30 % of 1.2 s), resting until 840 ms, rising to 1200 ms.
        assertTrue(ChatListTypingMotion.lift(180, 0) in 0.01f..0.99f, "dot 1 mid-fall at 180 ms")
        assertEquals(0f, ChatListTypingMotion.lift(360, 0), "dot 1 at rest at 360 ms")
        assertEquals(0f, ChatListTypingMotion.lift(839, 0), "dot 1 still resting at 839 ms")
        assertTrue(ChatListTypingMotion.lift(1_020, 0) in 0.01f..0.99f, "dot 1 mid-rise at 1020 ms")
        // EaseInOut: symmetric about the middle of the rise.
        val mid = ChatListTypingMotion.lift(1_020, 0)
        assertEquals(0.5f, mid, 0.02f, "dot 1 halfway up at the rise's midpoint")
    }

    @Test
    fun `a dot fades from half opacity at rest to full at its crest, and the static dot is at 90 percent`() {
        assertEquals(CHAT_LIST_TYPING_REST_ALPHA, ChatListTypingMotion.alpha(0f), "alpha at rest")
        assertEquals(CHAT_LIST_TYPING_CREST_ALPHA, ChatListTypingMotion.alpha(1f), "alpha at the crest")
        assertEquals(0.5f, CHAT_LIST_TYPING_REST_ALPHA, "rest alpha")
        assertEquals(1f, CHAT_LIST_TYPING_CREST_ALPHA, "crest alpha")
        assertEquals(0.9f, CHAT_LIST_TYPING_STATIC_ALPHA, "reduced-motion alpha")
    }
}
