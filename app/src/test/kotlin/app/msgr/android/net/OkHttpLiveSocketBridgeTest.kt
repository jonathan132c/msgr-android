package app.msgr.android.net

import app.msgr.core.live.LiveSocketListener
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-11.20-ANDROID: OkHttp's reader thread must never run envelope processing, or a receipt call that blocks past the
 * 25 s ping interval fails the socket on a missed pong. The bridge hands each event to the socket's own event thread,
 * in order.
 */
class OkHttpLiveSocketBridgeTest {
    private val forwarded = Collections.synchronizedList(mutableListOf<String>())
    private val release = CountDownLatch(1)
    private val closed = CountDownLatch(1)

    /** Records each event; every frame blocks until [release] opens, like a receipt stuck on the network. */
    private val listener =
        object : LiveSocketListener {
            override fun onOpen() {
                forwarded += "open"
            }

            override fun onFrame(text: String) {
                release.await(BOUND_SECONDS, TimeUnit.SECONDS)
                forwarded += "frame:$text"
            }

            override fun onClosed(code: Int) {
                forwarded += "closed:$code"
                closed.countDown()
            }

            override fun onFailure(httpStatus: Int?) {
                forwarded += "failure:$httpStatus"
                closed.countDown()
            }
        }

    /** The bridge never touches the socket for a forwarded event; any call here is a test failure. */
    private val socket =
        object : WebSocket {
            override fun cancel() = error("cancel")

            override fun close(
                code: Int,
                reason: String?,
            ): Boolean = error("close")

            override fun queueSize(): Long = error("queueSize")

            override fun request(): Request = error("request")

            override fun send(text: String): Boolean = error("send")

            override fun send(bytes: ByteString): Boolean = error("send")
        }

    @Test
    fun `a frame whose processing blocks does not block OkHttp's reader thread`() {
        val bridge = OkHttpLiveSocketFactory.Bridge(listener)

        assertTimeoutPreemptively(Duration.ofSeconds(BOUND_SECONDS)) {
            bridge.onMessage(socket, "a")
            bridge.onMessage(socket, "b")
            bridge.onClosed(socket, 1000, "")
        }
        release.countDown()

        assertTrue(closed.await(BOUND_SECONDS, TimeUnit.SECONDS), "onClosed never reached the listener: $forwarded")
        assertEquals(listOf("frame:a", "frame:b", "closed:1000"), forwarded.toList(), "forwarded events")
    }

    @Test
    fun `a failure is forwarded after the frames queued before it`() {
        val bridge = OkHttpLiveSocketFactory.Bridge(listener)
        release.countDown()

        bridge.onMessage(socket, "a")
        bridge.onFailure(socket, IllegalStateException("reset"), null)

        assertTrue(closed.await(BOUND_SECONDS, TimeUnit.SECONDS), "onFailure never reached the listener: $forwarded")
        assertEquals(listOf("frame:a", "failure:null"), forwarded.toList(), "forwarded events")
    }

    @Test
    fun `an event after the terminal one is dropped instead of throwing on the reader thread`() {
        val bridge = OkHttpLiveSocketFactory.Bridge(listener)
        release.countDown()

        bridge.onClosed(socket, 1000, "")
        bridge.onFailure(socket, IllegalStateException("late"), null)

        assertTrue(closed.await(BOUND_SECONDS, TimeUnit.SECONDS), "onClosed never reached the listener: $forwarded")
        assertEquals(listOf("closed:1000"), forwarded.toList(), "forwarded events")
    }

    private companion object {
        const val BOUND_SECONDS = 5L
    }
}
