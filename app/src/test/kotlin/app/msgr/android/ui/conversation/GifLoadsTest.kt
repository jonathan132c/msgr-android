package app.msgr.android.ui.conversation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.68-ANDROID (review nit on MSGR-5.14, AttachmentController.kt:135): every composed GifBubble starts a load
 * that holds a whole decrypted GIF (up to 16 MiB) in memory, and before this fix nothing limited how many ran at once —
 * a screen of GIFs held N x 16 MiB in flight. Each read here is held open by its own gate, so the number in flight is
 * counted, not timed: on a single-threaded event loop every load runs until it waits (on its gate or for a permit).
 */
class GifLoadsTest {
    @Test
    fun `no more than MAX_CONCURRENT GIF reads are in flight, and every load still completes`() = runBlocking {
        val loads = GifLoads(io = Dispatchers.Unconfined)
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val started = Channel<CompletableDeferred<ByteArray>>(Channel.UNLIMITED)

        val results =
            (0 until REQUESTED).map {
                async(start = CoroutineStart.UNDISPATCHED) {
                    loads.load(
                        read = {
                            val now = inFlight.incrementAndGet()
                            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                            val gate = CompletableDeferred<ByteArray>()
                            started.send(gate)
                            gate.await().also { inFlight.decrementAndGet() }
                        },
                        decode = { it },
                    )
                }
            }
        val inFlightBeforeRelease = inFlight.get()
        withTimeout(RELEASE_BUDGET_MS) {
            repeat(REQUESTED) { started.receive().complete(GIF) }
            results.awaitAll()
        }

        assertEquals(
            GifLoads.MAX_CONCURRENT,
            inFlightBeforeRelease,
            "reads in flight with $REQUESTED GIF bubbles composed and none finished",
        )
        assertEquals(GifLoads.MAX_CONCURRENT, peak.get(), "peak concurrent reads over the whole run")
        val playing = results.map { it.await() }.count { it is GifLoad.Playing }
        assertEquals(REQUESTED, playing, "loads that finished playing")
    }

    @Test
    fun `a load whose read fails releases its slot for the next`() = runBlocking {
        val loads = GifLoads(io = Dispatchers.Unconfined)

        val results =
            withTimeout(RELEASE_BUDGET_MS) {
                (0 until REQUESTED).map {
                    async { loads.load(read = { null }, decode = { it }) }
                }.awaitAll()
            }

        assertEquals(List(REQUESTED) { GifLoad.Fallback }, results, "every unreadable GIF falls back")
    }

    private companion object {
        const val REQUESTED = 8
        const val RELEASE_BUDGET_MS = 5_000L
        val GIF = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000;".toByteArray(Charsets.ISO_8859_1)
    }
}
