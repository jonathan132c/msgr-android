package app.msgr.core.live

import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** MSGR-3.7-ANDROID: the pull path pages until more == false and deletes each envelope only after its Ack. */
class MailboxFetcherTest {
    /** One ordered log shared by the processor (`ack:<guid>`) and the transport (`GET` / `DELETE <guid>`). */
    private val events = mutableListOf<String>()
    private var now = T0

    /** Serves [pages] in order to GET /messages; DELETE answers [deleteStatus]. Records every request. */
    private inner class ScriptedTransport(
        private val pages: List<String>,
        private val deleteStatus: (String) -> Int = { 200 },
    ) : HttpTransport {
        private var served = 0
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            check(request.authenticated) { "unauthenticated ${request.method} ${request.path}" }
            return when (request.method) {
                HttpMethod.GET -> {
                    events += "GET"
                    HttpResponse(200, pages[served++])
                }
                HttpMethod.DELETE -> {
                    val guid = request.path.removePrefix("/messages/")
                    events += "DELETE $guid"
                    HttpResponse(deleteStatus(guid), "{}")
                }
                else -> error("unexpected ${request.method} ${request.path}")
            }
        }

        val gets: Int get() = requests.count { it.method == HttpMethod.GET && it.path == "/messages" }
        val deletes: List<String> get() =
            requests.filter { it.method == HttpMethod.DELETE }.map { it.path.removePrefix("/messages/") }
    }

    private fun guid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun page(
        range: IntRange,
        more: Boolean,
    ): String = range.joinToString(",", prefix = """{"messages":[""", postfix = """],"more":$more}""") {
        """{"guid":"${guid(it)}","type":"ciphertext","sourceAci":"$PEER","sourceDeviceId":1,""" +
            """"timestamp":$T0,"content":"Y2lwaGVy"}"""
    }

    private val acking: (IncomingEnvelope) -> EnvelopeOutcome = {
        events += "ack:${it.guid}"
        EnvelopeOutcome.Ack(ReceiveResult.Stored("m", startedCountdown = false))
    }

    @Test
    fun `150 pending envelopes served as 100 then 50 take two GETs and 150 DELETEs, each after its Ack`() {
        val transport = ScriptedTransport(listOf(page(1..100, more = true), page(101..150, more = false)))

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Drained(150), result, "result")
        assertEquals(2, transport.gets, "GET /messages calls")
        val deletes = transport.deletes
        assertEquals(150, deletes.size, "DELETE calls")
        assertEquals((1..150).map(::guid).toSet(), deletes.toSet(), "one DELETE per distinct guid")
        (1..150).map(::guid).forEach { g ->
            val ack = events.indexOf("ack:$g")
            val delete = events.indexOf("DELETE $g")
            assertTrue(ack in 0 until delete, "envelope $g: ack at $ack, DELETE at $delete")
        }
    }

    @Test
    fun `an empty mailbox is one GET and nothing else`() {
        val transport = ScriptedTransport(listOf("""{"messages":[],"more":false}"""))

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Drained(0), result, "result")
        assertEquals(listOf("GET"), events, "events")
    }

    @Test
    fun `a passed deadline stops mid-page and never deletes an envelope it did not process`() {
        val transport = ScriptedTransport(listOf(page(1..100, more = true), page(101..150, more = false)))
        val deadline = T0 + 9_000
        val slow: (IncomingEnvelope) -> EnvelopeOutcome = {
            events += "ack:${it.guid}"
            now += 300 // each envelope takes 300 ms of the 9 s budget on the pinned clock
            EnvelopeOutcome.Ack(null)
        }

        val result = MailboxFetcher(transport, slow, { now }).drain(deadlineMs = deadline)

        assertEquals(DrainResult.BudgetExhausted(30), result, "result")
        assertEquals(1, transport.gets, "GET /messages calls")
        assertEquals((1..30).map(::guid), transport.deletes, "DELETEs")
        assertTrue(events.none { it == "ack:${guid(31)}" }, "envelope 31 was processed past the deadline")
    }

    @Test
    fun `a 404 DELETE counts as done, since the socket ack may already have removed the envelope`() {
        val transport = ScriptedTransport(listOf(page(1..2, more = false))) { 404 }

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Drained(2), result, "result")
    }

    @Test
    fun `a throwing processor skips that DELETE and ends the drain after its page`() {
        // Every page claims more, so a fetcher that kept going after a failure would loop forever.
        val transport = ScriptedTransport(List(3) { page(1..3, more = true) })
        val failing: (IncomingEnvelope) -> EnvelopeOutcome = {
            events += "ack:${it.guid}"
            if (it.guid == guid(2)) throw IOException("msgr.db closed")
            EnvelopeOutcome.Ack(null)
        }

        val result = MailboxFetcher(transport, failing, { now }).drain()

        assertEquals(DrainResult.EnvelopeFailed(2), result, "result")
        assertEquals(1, transport.gets, "GET /messages calls")
        assertEquals(listOf(guid(1), guid(3)), transport.deletes, "DELETEs")
    }

    @Test
    fun `no response or an error status ends the drain as Failed without throwing`() {
        val offline =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = throw IOException("offline")
            }
        val unauthorized =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = HttpResponse(401, "{}")
            }

        assertEquals(DrainResult.Failed(0, null), MailboxFetcher(offline, acking, { now }).drain(), "offline")
        assertEquals(DrainResult.Failed(0, 401), MailboxFetcher(unauthorized, acking, { now }).drain(), "401")
        assertTrue(events.isEmpty(), "an envelope was processed: $events")
    }

    @Test
    fun `a failed DELETE stops the drain`() {
        val transport = ScriptedTransport(listOf(page(1..3, more = false))) { if (it == guid(2)) 500 else 200 }

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Failed(1, 500), result, "result")
        assertEquals(listOf(guid(1), guid(2)), transport.deletes, "DELETEs")
    }

    @Test
    fun `a page that claims more but brings no new guid ends the drain instead of looping`() {
        // MSGR-11.20-ANDROID: a server that keeps re-serving the same page with more == true would spin a deadline-free
        // foreground drain forever.
        val transport = ScriptedTransport(List(3) { page(1..3, more = true) })

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Stalled(3), result, "result")
        assertEquals(2, transport.gets, "GET /messages calls")
        assertEquals((1..3).map(::guid), transport.deletes, "DELETEs")
    }

    @Test
    fun `an empty page that claims more ends the drain`() {
        val transport = ScriptedTransport(List(3) { """{"messages":[],"more":true}""" })

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Stalled(0), result, "result")
        assertEquals(1, transport.gets, "GET /messages calls")
    }

    @Test
    fun `a drain with no deadline stops after MAX_DRAIN_PAGES pages`() {
        val transport = ScriptedTransport((1..MAX_DRAIN_PAGES + 1).map { page(it..it, more = true) })

        val result = MailboxFetcher(transport, acking, { now }).drain()

        assertEquals(DrainResult.Stalled(MAX_DRAIN_PAGES), result, "result")
        assertEquals(MAX_DRAIN_PAGES, transport.gets, "GET /messages calls")
        assertEquals((1..MAX_DRAIN_PAGES).map(::guid), transport.deletes, "DELETEs")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
