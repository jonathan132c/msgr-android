package app.msgr.android.ui.conversation

import app.msgr.android.ui.theme.MsgrDimens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The typing row's motion math (MSGR-3.16-ANDROID): the shimmer gradient offset the row's brush is drawn from, and
 * the dots' bounce timing, against the Conversation artboard's keyframes.
 */
class TypingAnimationTest {
    private val width = 200f

    private fun offsetAt(ms: Long): Float = TypingMotion.shimmerSpan(TypingMotion.shimmerFraction(ms), width).startX

    @Test
    fun `the shimmer offset moves by 900 ms and is back at its start at 1800 ms`() {
        val start = offsetAt(0)
        val half = offsetAt(900)
        val full = offsetAt(1_800)
        assertNotEquals(start, half, "offset at 0 ms ($start) equals offset at 900 ms ($half)")
        assertEquals(start, full, "offset at 1800 ms was $full, at 0 ms $start")
    }

    @Test
    fun `the gradient starts off the text and sweeps left to right across one cycle`() {
        val span = TypingMotion.shimmerSpan(0f, width)
        assertEquals(-1.5f * width, span.startX, "start x at the cycle start was ${span.startX}")
        assertEquals(MsgrDimens.TYPING_SHIMMER_SIZE * width, span.endX - span.startX, "gradient width was $span")
        val offsets = (0L until 1_800L step 50L).map(::offsetAt)
        offsets.zipWithNext().forEach { (before, after) ->
            assertTrue(after > before, "offset went from $before to $after; it must only grow within a cycle")
        }
        // The highlight (the gradient's 50 % stop) crosses the whole text: before its start, past its end.
        val firstMid = TypingMotion.shimmerSpan(0f, width).let { it.startX + (it.endX - it.startX) / 2 }
        val lastMid = TypingMotion.shimmerSpan(0.999f, width).let { it.startX + (it.endX - it.startX) / 2 }
        assertTrue(firstMid < 0f && lastMid > width, "highlight centre ran from $firstMid to $lastMid over $width")
    }

    @Test
    fun `the dots start 0, 150 and 300 ms apart, peak in that order and repeat every 1200 ms`() {
        val peaks =
            (0 until TypingMotion.DOTS).map { dot ->
                (0L until 1_200L).maxBy { TypingMotion.dotLift(it, dot) }
            }
        assertEquals(listOf(360L, 510L, 660L), peaks, "peak times per dot")
        (0 until TypingMotion.DOTS).forEach { dot ->
            assertEquals(1f, TypingMotion.dotLift(peaks[dot], dot), 1e-6f, "dot $dot lift at its peak")
            (0L until 1_200L step 10L).forEach { t ->
                assertEquals(
                    TypingMotion.dotLift(t, dot),
                    TypingMotion.dotLift(t + 1_200L, dot),
                    "dot $dot at $t ms vs ${t + 1_200} ms",
                )
            }
        }
        // Before its delay a later dot rests, like a CSS animation-delay; it leaves rest right after it.
        assertEquals(0f, TypingMotion.dotLift(150, 1), "dot 1 at its own start")
        assertEquals(0f, TypingMotion.dotLift(100, 2), "dot 2 before its 300 ms start")
        assertTrue(TypingMotion.dotLift(320, 2) > 0f, "dot 2 has not left rest 20 ms after its start")
    }

    @Test
    fun `a dot fades from half to full opacity with its lift, and the loop wraps both cycles cleanly`() {
        assertEquals(MsgrDimens.TYPING_DOT_MIN_ALPHA, TypingMotion.dotAlpha(0f), "alpha at rest")
        assertEquals(1f, TypingMotion.dotAlpha(1f), "alpha at the peak")
        assertEquals(0, TypingMotion.LOOP_MS % MsgrDimens.TYPING_SHIMMER_MS, "loop vs shimmer cycle")
        assertEquals(0, TypingMotion.LOOP_MS % MsgrDimens.TYPING_BOUNCE_MS, "loop vs bounce cycle")
    }
}
