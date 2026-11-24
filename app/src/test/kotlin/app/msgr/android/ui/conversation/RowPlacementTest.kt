package app.msgr.android.ui.conversation

import androidx.compose.animation.core.tween
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.messageRowGrowEasing
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * How `Modifier.animateItem()` places the message list's rows (MSGR-21.1-ANDROID): row-grow's 280 ms glide on its
 * curve, held off while a new row's own height grows (that growth moves the rows then) and with motion off.
 */
class RowPlacementTest {
    @Test
    fun `with motion on and nothing growing the rows glide over row-grow's 280 ms on its curve`() {
        val spec = rowPlacement(motionEnabled = true, growing = false)
        val expected = tween<IntOffset>(durationMillis = 280, easing = MsgrDimens.messageRowGrowEasing)
        assertEquals(expected, spec, "placement was $spec")
    }

    @Test
    fun `while a new row grows the rows are placed at once, so no placement chases the growth`() {
        val spec = rowPlacement(motionEnabled = true, growing = true)
        assertNull(spec, "placement while growing was $spec")
    }

    @Test
    fun `with animations removed nothing but opacity moves`() {
        assertNull(rowPlacement(motionEnabled = false, growing = false), "placement with motion off")
        assertNull(rowPlacement(motionEnabled = false, growing = true), "placement with motion off, growing")
    }

    @Test
    fun `an entrance holds the placement off from its start until it ends, and a reduced fade never does`() {
        val entrances = MessageEntrances()
        assertEquals(false, entrances.growing, "growing before anything entered")

        entrances.start(plan("in0"), motionEnabled = false)
        assertEquals(false, entrances.growing, "growing for a reduced-motion fade")
        entrances.of("in0")!!.drawn = true
        runFrames(entrances)

        entrances.start(plan("in1"), motionEnabled = true)
        assertEquals(true, entrances.growing, "growing in the composition that starts an entrance")
        entrances.of("in1")!!.drawn = true
        val frames = runFrames(entrances)
        assertEquals(false, entrances.growing, "growing once the entrance ended")
        assertEquals(null, entrances.of("in1"), "the finished entrance is still running")
        check(frames.toLong() * FRAME_MS >= MessageMotion.receiveMs) { "the entrance ended after $frames frames" }
    }

    private fun plan(id: String) = EntrancePlan(listOf(Entrance(id, EntranceKind.Receive, 0L)), false)

    /** Runs [entrances]' frame loop to its end on a 16 ms clock, returning how many frames it took. */
    private fun runFrames(entrances: MessageEntrances): Int {
        val clock = SteppedClock()
        runBlocking(clock) { entrances.run() }
        return clock.frames
    }

    private class SteppedClock : MonotonicFrameClock {
        var frames = 0

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frames += 1
            check(frames < MAX_FRAMES) { "the frame loop did not end within $MAX_FRAMES frames" }
            return onFrame(frames * FRAME_MS * NANOS_PER_MS)
        }
    }

    private companion object {
        const val FRAME_MS = 16L
        const val NANOS_PER_MS = 1_000_000L
        const val MAX_FRAMES = 1_000
    }
}
