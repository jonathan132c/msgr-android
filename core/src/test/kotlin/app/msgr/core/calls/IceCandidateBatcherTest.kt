package app.msgr.core.calls

import app.msgr.core.content.IceCandidate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** MSGR-8.2-ANDROID: ICE candidates trickle in batches every 100 ms, on a pinned clock. */
class IceCandidateBatcherTest {
    private var now = 0L
    private val batches = mutableListOf<List<IceCandidate>>()
    private val batcher = IceCandidateBatcher({ now }, { batches += it })

    private fun candidate(index: Int) = IceCandidate("0", 0, "candidate:$index 1 udp 1 192.0.2.$index 5000 typ host")

    @Test
    fun `candidates within 100 ms of the first go out as one batch`() {
        batcher.add(candidate(1))
        now += 40
        batcher.add(candidate(2))
        now += 59
        assertFalse(batcher.tick(), "a batch went out at 99 ms")
        batcher.add(candidate(3))

        now += 1
        assertTrue(batcher.tick(), "no batch at 100 ms")

        assertEquals(listOf(listOf(candidate(1), candidate(2), candidate(3))), batches, "batches")
    }

    @Test
    fun `a candidate after a flush starts the next batch`() {
        batcher.add(candidate(1))
        now += 100
        batcher.tick()
        batcher.add(candidate(2))
        now += 50
        assertFalse(batcher.tick(), "the second batch went out after 50 ms")
        now += 50
        batcher.tick()

        assertEquals(listOf(listOf(candidate(1)), listOf(candidate(2))), batches, "batches")
    }

    @Test
    fun `an empty batcher sends nothing, and flushNow sends at once`() {
        now += 1_000
        assertFalse(batcher.tick(), "an empty tick sent a batch")
        assertFalse(batcher.flushNow(), "an empty flush sent a batch")

        batcher.add(candidate(1))
        assertTrue(batcher.flushNow(), "flushNow kept the candidate")
        assertEquals(1, batches.size, "batches after flushNow: $batches")

        batcher.add(candidate(2))
        batcher.clear()
        now += 500
        assertFalse(batcher.tick(), "a cleared candidate was sent")
    }
}
