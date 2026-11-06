package app.msgr.android.ui.conversation

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseIn
import androidx.compose.ui.unit.dp
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.messageReceiveEasing
import app.msgr.android.ui.theme.messageRowGrowEasing
import app.msgr.android.ui.theme.messageSendEasing
import app.msgr.android.ui.theme.messageSendFromCorner
import app.msgr.android.ui.theme.messageTypingOutEasing
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The message send/receive motion (MSGR-21.1-ANDROID) against the MessageMotion artboard's CSS keyframes: sampled at
 * 0 / 55 % / 100 % of send-in and 0 / 35 % / 100 % of recv-in, the four durations, the bursts' 70 ms, the 150 ms
 * reduced-motion fade, and the curves.
 */
class MessageMotionTest {
    @Test
    fun `the durations are the artboard's 380, 340, 280 and 140 ms, and the reduced fade is 150 ms`() {
        val durations =
            listOf(
                MessageMotion.sendMs,
                MessageMotion.receiveMs,
                MessageMotion.rowGrowMs,
                MessageMotion.typingOutMs,
                MessageMotion.reducedFadeMs,
            )
        assertEquals(listOf(380L, 340L, 280L, 140L, 150L), durations, "durations were $durations")
    }

    @Test
    fun `send-in starts at the composer field, offset, scaled and at 0_9 opacity in the field's look`() {
        val start = MessageMotion.send(0L)
        assertClose(-56f, start.offsetXDp, "send offset x at 0 ms")
        assertClose(74f, start.offsetYDp, "send offset y at 0 ms")
        assertClose(0.9f, start.scaleX, "send scale x at 0 ms")
        assertClose(0.82f, start.scaleY, "send scale y at 0 ms")
        assertClose(0.9f, start.alpha, "send opacity at 0 ms")
        assertClose(0f, start.fill, "send fill progress at 0 ms")
        assertClose(0f, start.shape, "send corner progress at 0 ms")
        assertClose(0f, start.height, "row height at 0 ms")
        assertEquals(15.dp, MsgrDimens.messageSendFromCorner, "the field's corner radius")
    }

    @Test
    fun `send-in's fill and ink have become the accent bubble's by 55 percent`() {
        val crossFaded = MessageMotion.send(SEND_55)
        // Early in the stretch it is part-way (the overshooting curve then clamps it at 1 a little before 55 %).
        val early = MessageMotion.send(EARLY_MS)
        assertClose(1f, crossFaded.fill, "send fill progress at $SEND_55 ms")
        assertTrue(early.fill > 0f && early.fill < 1f, "fill progress at $EARLY_MS ms was ${early.fill}")
        // Still moving (by then the overshooting curve may be just past its resting place, so either side of it).
        assertTrue(abs(crossFaded.offsetYDp) > 0.01f, "send already at rest at 55 %: offset ${crossFaded.offsetYDp}dp")
    }

    @Test
    fun `send-in rests at 380 ms`() {
        assertRest(MessageMotion.send(380L), "send at 380 ms")
        assertRest(MessageMotion.send(1_000L), "send long after the end")
    }

    @Test
    fun `before its delay runs out an entrance holds its first frame`() {
        assertEquals(MessageMotion.send(0L), MessageMotion.send(-70L), "send during its delay")
        assertEquals(MessageMotion.receive(0L), MessageMotion.receive(-140L), "receive during its delay")
    }

    @Test
    fun `recv-in starts 96dp below at 0_94 and transparent`() {
        val start = MessageMotion.receive(0L)
        assertClose(0f, start.offsetXDp, "receive offset x at 0 ms")
        assertClose(96f, start.offsetYDp, "receive offset y at 0 ms")
        assertClose(0.94f, start.scaleX, "receive scale x at 0 ms")
        assertClose(0.94f, start.scaleY, "receive scale y at 0 ms")
        assertClose(0f, start.alpha, "receive opacity at 0 ms")
        assertClose(1f, start.fill, "a received bubble keeps its own fill")
    }

    @Test
    fun `recv-in is fully opaque by 35 percent and still moving`() {
        val opaque = MessageMotion.receive(RECEIVE_35)
        val early = MessageMotion.receive(EARLY_MS)
        assertClose(1f, opaque.alpha, "receive opacity at $RECEIVE_35 ms")
        assertTrue(early.alpha > 0f && early.alpha < 1f, "receive opacity at $EARLY_MS ms was ${early.alpha}")
        assertTrue(abs(opaque.offsetYDp) > 0.01f, "receive already at rest at 35 %: offset ${opaque.offsetYDp}dp")
    }

    @Test
    fun `recv-in rests at 340 ms`() {
        assertRest(MessageMotion.receive(340L), "receive at 340 ms")
    }

    @Test
    fun `a new row opens to its measured height over 280 ms`() {
        val samples = listOf(0L, 140L, 279L, 280L).map { MessageMotion.rowHeight(it) }
        assertClose(0f, samples[0], "row height at 0 ms")
        assertTrue(samples[1] in 0.5f..1f, "row height at 140 ms was ${samples[1]}")
        assertTrue(samples[2] < 1f, "row height at 279 ms was ${samples[2]}")
        assertClose(1f, samples[3], "row height at 280 ms")
    }

    @Test
    fun `the typing row fades out and lifts 6dp over 140 ms`() {
        assertClose(1f, MessageMotion.typingOutAlpha(0L), "typing opacity at 0 ms")
        assertClose(0f, MessageMotion.typingOutOffsetDp(0L), "typing offset at 0 ms")
        assertClose(0f, MessageMotion.typingOutAlpha(140L), "typing opacity at 140 ms")
        assertClose(-6f, MessageMotion.typingOutOffsetDp(140L), "typing offset at 140 ms")
        // ease-in: slow start, so half-way it has faded less than half.
        val halfway = MessageMotion.typingOutAlpha(70L)
        assertTrue(halfway > 0.5f, "typing opacity at 70 ms was $halfway")
    }

    @Test
    fun `rows arriving together start 70 ms apart in order`() {
        val delays = (0..2).map { MessageMotion.staggerDelay(it) }
        assertEquals(listOf(0L, 70L, 140L), delays, "stagger delays were $delays")
    }

    @Test
    fun `with motion off an entrance is a 150 ms opacity fade and nothing else moves`() {
        val samples = listOf(0L, 75L, 150L).map { MessageMotion.reduced(it) }
        assertEquals(listOf(0f, 0.5f, 1f), samples.map { it.alpha }, "reduced opacity at 0/75/150 ms")
        samples.forEach { frame -> assertRest(frame.copy(alpha = 1f), "reduced frame at ${frame.alpha} opacity") }
    }

    @Test
    fun `the curves are the artboard's cubic-beziers and ease-in`() {
        val curves =
            mapOf(
                "send" to (MsgrDimens.messageSendEasing to CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.12f)),
                "receive" to (MsgrDimens.messageReceiveEasing to CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.1f)),
                "row" to (MsgrDimens.messageRowGrowEasing to CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)),
                "typing-out" to (MsgrDimens.messageTypingOutEasing to EaseIn),
            )
        curves.forEach { (name, pair) ->
            val (actual, expected) = pair
            (1..19).map { it / 20f }.forEach { x ->
                assertClose(expected.transform(x), actual.transform(x), "$name curve at $x")
            }
        }
        assertEquals(EaseIn.transform(0.5f), CubicBezierEasing(0.42f, 0f, 1f, 1f).transform(0.5f), "CSS ease-in")
    }

    @Test
    fun `send overshoots slightly past its resting place, receive springs a little, the row does not`() {
        val sendPeak = (200L..379L).maxOf { 1f - MessageMotion.send(it).offsetYDp / 74f }
        val receivePeak = (150L..339L).maxOf { 1f - MessageMotion.receive(it).offsetYDp / 96f }
        val rowPeak = (0L..280L).maxOf { MessageMotion.rowHeight(it) }
        assertTrue(sendPeak > 1f, "send never passes its resting place: peak progress $sendPeak")
        assertTrue(receivePeak > 1f, "receive never passes its resting place: peak progress $receivePeak")
        assertTrue(sendPeak > receivePeak, "send peak $sendPeak not above receive peak $receivePeak (1.12 vs 1.1)")
        assertClose(1f, rowPeak, "row height peak")
        val opacities =
            (0L..380L).map { MessageMotion.send(it).alpha } + (0L..340L).map { MessageMotion.receive(it).alpha }
        assertTrue(opacities.all { it in 0f..1f }, "an opacity left 0..1: ${opacities.filter { it !in 0f..1f }}")
    }

    /** Every property of [frame] at its resting value (0 and -0 alike for the offsets). */
    private fun assertRest(
        frame: MotionFrame,
        label: String,
    ) {
        val rest = MotionFrame.REST
        assertClose(rest.offsetXDp, frame.offsetXDp, "$label: offset x")
        assertClose(rest.offsetYDp, frame.offsetYDp, "$label: offset y")
        assertClose(rest.scaleX, frame.scaleX, "$label: scale x")
        assertClose(rest.scaleY, frame.scaleY, "$label: scale y")
        assertClose(rest.alpha, frame.alpha, "$label: opacity")
        assertClose(rest.fill, frame.fill, "$label: fill progress")
        assertClose(rest.shape, frame.shape, "$label: corner progress")
        assertClose(rest.height, frame.height, "$label: row height")
    }

    private fun assertClose(
        expected: Float,
        actual: Float,
        label: String,
    ) {
        assertTrue(abs(expected - actual) <= EPSILON, "$label was $actual, expected $expected")
    }

    private companion object {
        const val SEND_55 = 209L // 55 % of 380 ms
        const val RECEIVE_35 = 119L // 35 % of 340 ms
        const val EARLY_MS = 16L // one frame in
        const val EPSILON = 0.001f
    }
}
