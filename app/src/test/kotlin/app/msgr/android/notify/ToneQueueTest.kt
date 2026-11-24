package app.msgr.android.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-11.107-ANDROID: SoundPoolOutput now builds its SoundPool on a worker thread, so a tone can be asked for before
 * the pool even exists. ToneQueue holds the one rule for that, pure so it tests on the JVM: a tone asked for before
 * its sample is ready waits and starts exactly once when it is (whichever of "samples issued" and "load complete"
 * comes last); a ready tone starts at once; a failed load drops the waiting tone silently, as before.
 */
class ToneQueueTest {
    private val queue = ToneQueue()

    private val samples = mapOf(MessageTone.Incoming to INCOMING, MessageTone.Outgoing to OUTGOING)

    @Test
    fun `a send before the pool exists waits and plays once its sample loads`() {
        assertNull(queue.request(MessageTone.Outgoing), "started before the pool existed")

        assertEquals(emptyList<ToneQueue.Ready>(), queue.issued(samples), "started before the load completed")
        val started = queue.loaded(OUTGOING, ok = true)

        assertEquals(listOf(ToneQueue.Ready(MessageTone.Outgoing, OUTGOING)), started, "started on load")
    }

    @Test
    fun `a load that completes before the sample ids are recorded still plays the waiting tone`() {
        assertNull(queue.request(MessageTone.Outgoing), "started before the pool existed")

        assertEquals(emptyList<ToneQueue.Ready>(), queue.loaded(OUTGOING, ok = true), "started without an id")
        val started = queue.issued(samples)

        assertEquals(listOf(ToneQueue.Ready(MessageTone.Outgoing, OUTGOING)), started, "started once issued")
    }

    @Test
    fun `a tone asked for twice before its sample loads plays once`() {
        queue.request(MessageTone.Outgoing)
        queue.request(MessageTone.Outgoing)
        queue.issued(samples)

        val started = queue.loaded(OUTGOING, ok = true)

        assertEquals(1, started.size, "starts for two asks before the load: $started")
    }

    @Test
    fun `a ready tone starts at once and nothing waits behind it`() {
        queue.issued(samples)
        queue.loaded(OUTGOING, ok = true)

        assertEquals(ToneQueue.Ready(MessageTone.Outgoing, OUTGOING), queue.request(MessageTone.Outgoing), "ready")
        assertEquals(emptyList<ToneQueue.Ready>(), queue.loaded(INCOMING, ok = true), "a later load replays nothing")
    }

    @Test
    fun `only the tone whose sample loaded starts`() {
        queue.request(MessageTone.Incoming)
        queue.request(MessageTone.Outgoing)
        queue.issued(samples)

        val started = queue.loaded(INCOMING, ok = true)

        assertEquals(listOf(ToneQueue.Ready(MessageTone.Incoming, INCOMING)), started, "started on the first load")
    }

    @Test
    fun `a failed load drops the waiting tone silently`() {
        queue.request(MessageTone.Outgoing)
        queue.issued(samples)

        assertEquals(emptyList<ToneQueue.Ready>(), queue.loaded(OUTGOING, ok = false), "started after a failed load")
        assertNull(queue.request(MessageTone.Outgoing), "a failed sample is never ready")
        assertEquals(emptyList<ToneQueue.Ready>(), queue.loaded(INCOMING, ok = true), "the failed tone replayed")
    }

    private companion object {
        const val INCOMING = 1
        const val OUTGOING = 2
    }
}
