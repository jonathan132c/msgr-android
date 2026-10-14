package app.msgr.core.live

import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.RecordingLogger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException

/** MSGR-3.7-ANDROID: the socket acks only what the processor acked, backs off on failure, and stops on 4409/401. */
class WebSocketClientTest {
    private val log = mutableListOf<String>()
    private val scheduler = FakeScheduler()
    private val logger = RecordingLogger()

    private fun frame(guid: String): String {
        val head = """{"guid":"$guid","type":"ciphertext","sourceAci":"$PEER","sourceDeviceId":1,"""
        return head + """"timestamp":$T0,"content":"Y2lwaGVy"}"""
    }

    private fun client(
        factory: LiveSocketFactory,
        random: () -> Double = { 0.5 },
        onConnected: () -> Unit = {},
        onUnauthorized: () -> Unit = {},
        processor: (IncomingEnvelope) -> EnvelopeOutcome = {
            log += "processed:${it.guid}"
            EnvelopeOutcome.Ack(ReceiveResult.Stored("m", startedCountdown = false))
        },
    ) = WebSocketClient(
        factory = factory,
        processor = processor,
        scheduler = scheduler,
        backoff = ReconnectBackoff(random),
        onConnected = onConnected,
        onUnauthorized = onUnauthorized,
        logger = logger,
    )

    @Test
    fun `each frame is acked only after the processor returned Ack, and a throwing frame is never acked`() {
        val factory = FakeLiveSocketFactory(log)
        val ws =
            client(factory) { envelope ->
                log += "processed:${envelope.guid}"
                if (envelope.guid == "g2") throw IOException("msgr.db closed")
                EnvelopeOutcome.Ack(ReceiveResult.Stored("m-${envelope.guid}", startedCountdown = false))
            }
        ws.start()
        val socket = factory.last
        socket.listener.onOpen()

        listOf("g1", "g2", "g3").forEach { socket.listener.onFrame(frame(it)) }

        assertEquals(listOf("""{"ack":"g1"}""", """{"ack":"g3"}"""), socket.sent, "ack frames sent")
        assertEquals(
            listOf(
                "processed:g1",
                """sent:{"ack":"g1"}""",
                "processed:g2",
                "processed:g3",
                """sent:{"ack":"g3"}""",
            ),
            log,
            "event order (every ack after its processing; frame 3 processed after frame 2 threw)",
        )
        assertTrue(socket.sent.none { "g2" in it }, "frame 2 was acked: ${socket.sent}")
        val failure = "msgr.socket envelope_process_failed java.io.IOException msgr.db closed"
        assertTrue(failure in logger.lines, "log ${logger.lines}")
    }

    @Test
    fun `a malformed frame is logged and not acked, and the next frame still is`() {
        val factory = FakeLiveSocketFactory(log)
        val ws = client(factory)
        ws.start()
        factory.last.listener.onOpen()

        factory.last.listener.onFrame("""{"ack":"nope"}""")
        factory.last.listener.onFrame(frame("g4"))

        assertEquals(listOf("""{"ack":"g4"}"""), factory.last.sent, "acks")
        assertTrue("msgr.socket socket_frame_malformed" in logger.lines, "log ${logger.lines}")
        assertTrue(logger.lines.none { "g4" in it }, "a guid reached the log: ${logger.lines}")
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.0, 0.5, 1.0])
    fun `five failed connects wait 1, 2, 4, 8 and 16 s within 20 percent`(jitter: Double) {
        val factory = FakeLiveSocketFactory(log) { socket -> socket.listener.onFailure(null) }
        val ws = client(factory, random = { jitter })

        ws.start()
        repeat(4) { scheduler.runNext() }

        assertEquals(5, factory.sockets.size, "connect attempts")
        val expected = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L)
        assertEquals(5, scheduler.delays.size, "delays ${scheduler.delays}")
        scheduler.delays.zip(expected).forEach { (actual, base) ->
            val bounds = (base * 0.8).toLong()..(base * 1.2).toLong()
            assertTrue(actual in bounds, "delay $actual for base $base (jitter $jitter)")
        }
        assertEquals(WebSocketClient.State.Waiting, ws.state, "state after five failures")
    }

    @Test
    fun `a 4409 close schedules no reconnect, and only the next start connects again`() {
        val factory = FakeLiveSocketFactory(log)
        val ws = client(factory)
        ws.start()
        factory.last.listener.onOpen()

        factory.last.listener.onClosed(WebSocketClient.CLOSE_REPLACED)

        assertEquals(emptyList<Long>(), scheduler.delays, "a 4409 scheduled a reconnect")
        assertEquals(WebSocketClient.State.Replaced, ws.state, "state after 4409")
        assertEquals(1, factory.sockets.size, "sockets before the next foreground")
        ws.start()
        assertEquals(2, factory.sockets.size, "the next start did not reconnect")
    }

    @Test
    fun `a 401 upgrade calls onUnauthorized once, schedules nothing, and start never retries`() {
        var unauthorized = 0
        val factory =
            FakeLiveSocketFactory(log) { socket -> socket.listener.onFailure(WebSocketClient.HTTP_UNAUTHORIZED) }
        val ws = client(factory, onUnauthorized = { unauthorized++ })

        ws.start()
        ws.start()

        assertEquals(1, unauthorized, "onUnauthorized calls")
        assertEquals(emptyList<Long>(), scheduler.delays, "a 401 scheduled a reconnect")
        assertEquals(1, factory.sockets.size, "a 401 was retried")
        assertEquals(WebSocketClient.State.Unauthorized, ws.state, "state")
    }

    @Test
    fun `any other close reconnects, and a received frame resets the backoff`() {
        val factory = FakeLiveSocketFactory(log)
        val ws = client(factory, random = { 0.5 })
        ws.start()
        factory.last.listener.onFailure(null)
        scheduler.runNext()
        factory.last.listener.onFailure(null)
        scheduler.runNext()
        assertEquals(listOf(1_000L, 2_000L), scheduler.delays, "delays before a frame")

        factory.last.listener.onOpen()
        factory.last.listener.onFrame(frame("g5"))
        factory.last.listener.onClosed(1006)

        assertEquals(listOf(1_000L, 2_000L, 1_000L), scheduler.delays, "delay after a frame reset the backoff")
    }

    @Test
    fun `every successful connect calls onConnected`() {
        var connected = 0
        val factory = FakeLiveSocketFactory(log)
        val ws = client(factory, onConnected = { connected++ })
        ws.start()
        factory.last.listener.onOpen()
        factory.last.listener.onClosed(1001)
        scheduler.runNext()
        factory.last.listener.onOpen()

        assertEquals(2, connected, "onConnected calls")
        assertEquals(WebSocketClient.State.Open, ws.state, "state")
    }

    @Test
    fun `stop closes with 1000, cancels the scheduled reconnect and ignores the old socket's events`() {
        val factory = FakeLiveSocketFactory(log)
        val ws = client(factory)
        ws.start()
        val first = factory.last
        first.listener.onOpen()

        ws.stop()
        first.listener.onClosed(1000)
        first.listener.onFrame(frame("g6"))

        assertEquals(WebSocketClient.CLOSE_NORMAL, first.closedWith, "close code")
        assertEquals(0, scheduler.pending, "a stopped client scheduled a reconnect: ${scheduler.delays}")
        assertTrue(first.sent.isEmpty(), "a stopped socket's frame was processed: ${first.sent}")
        assertEquals(WebSocketClient.State.Stopped, ws.state, "state")

        ws.start()
        assertEquals(2, factory.sockets.size, "start after stop did not connect")
    }

    @Test
    fun `stop while waiting calls the reconnect off`() {
        val factory = FakeLiveSocketFactory(log) { socket -> socket.listener.onFailure(null) }
        val ws = client(factory)
        ws.start()
        assertEquals(1, scheduler.pending, "pending reconnects")

        ws.stop()

        assertEquals(0, scheduler.pending, "the scheduled reconnect survived stop()")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
