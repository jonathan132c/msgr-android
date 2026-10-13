package app.msgr.core.discovery

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.8-ANDROID AC2 over [FakeDiscoveryServer] on a test clock: 2,500 address-book numbers are exactly three
 * batched lookups whose bodies hold only hashes, paced to the server's 2-per-minute window so the third waits rather
 * than drawing a 429. Time moves only through the injected sleeper, so nothing really sleeps.
 */
class ContactDiscoveryTest {
    private var now = T0
    private val waits = mutableListOf<Long>()
    private val sleeper: (Long) -> Unit = { ms ->
        waits += ms
        now += ms
    }
    private val server = FakeDiscoveryServer({ now })

    /** 2,500 distinct numbers, written the way an address book holds them. */
    private val addressBook = (0 until 2_500).map { "+1 (555) ${"%03d".format(it / 100)}-${"%04d".format(it)}" }
    private val e164s = addressBook.map { checkNotNull(PhoneNumbers.normalize(it)) { "fixture $it" } }

    private fun discovery(transport: HttpTransport = server.transport(SELF)): ContactDiscovery {
        val client = DefaultDiscoveryClient(transport)
        return ContactDiscovery(client, { now }, sleeper)
    }

    private fun hashesOf(request: HttpRequest): List<String> {
        val body = Json.parseToJsonElement(checkNotNull(request.jsonBody)) as JsonObject
        assertEquals(setOf("hashes"), body.keys, "lookup body keys")
        return (body.getValue("hashes") as JsonArray).map { it.jsonPrimitive.content }
    }

    @Test
    fun `2,500 numbers are exactly three lookups of 1,000, 1,000 and 500 hashes and nothing else`() {
        assertEquals(2_500, e164s.toSet().size, "fixture numbers are not distinct")

        val result = discovery().run(addressBook, SELF)

        assertTrue(result is DiscoveryRunResult.Done && result.complete, "run -> $result")
        val lookups = server.lookupCalls.map { it.request }
        assertEquals(listOf(1_000, 1_000, 500), lookups.map { hashesOf(it).size }, "batch sizes")
        lookups.forEach { assertEquals(HttpMethod.POST, it.method, "lookup method") }
        assertEquals(1, server.calls.count { it.request.path == "/discovery/pepper" }, "pepper fetches")
        assertEquals(4, server.calls.size, "requests ${server.calls.map { it.request.path }}")
    }

    @Test
    fun `the request bodies contain only hashes, never a raw or E164 number`() {
        discovery().run(addressBook, SELF)

        val pattern = Regex("^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw048]=$")
        val bodies = server.calls.mapNotNull { it.request.jsonBody }
        server.lookupCalls.forEach { call ->
            hashesOf(call.request).forEach { assertTrue(pattern.matches(it), "not a number_hash: $it") }
        }
        val sent = server.lookupCalls.flatMap { hashesOf(it.request) }.toSet()
        assertEquals(e164s.map(server::hashOf).toSet(), sent, "the hashes sent are not the numbers' hashes")
        addressBook.zip(e164s).forEach { (raw, e164) ->
            val national = e164.removePrefix("+1")
            bodies.forEach { body ->
                assertTrue(raw !in body && e164 !in body && national !in body, "a body carries number $e164")
            }
        }
    }

    @Test
    fun `the third lookup waits for the sliding window instead of drawing a 429`() {
        discovery().run(addressBook, SELF)

        val lookups = server.lookupCalls
        assertEquals(listOf(200, 200, 200), lookups.map { it.status }, "lookup statuses")
        assertEquals(1, waits.size, "sleeps $waits")
        val gap = lookups[2].at - lookups[0].at
        assertTrue(gap >= 60_000, "the third lookup came only $gap ms after the first")
        assertEquals(lookups[0].at, lookups[1].at, "the second lookup waited although the window allowed it")
    }

    @Test
    fun `matches map back to local numbers, skipping this account, strangers' hashes and bad acis`() {
        server.register(PEER, e164s[42])
        server.register(SELF, e164s[7])
        server.register(HIDDEN, e164s[99])
        server.transport(HIDDEN).execute(
            HttpRequest(HttpMethod.PUT, "/accounts/discoverability", """{"byNumber":false}""", true),
        )
        server.register(STRANGER, "+447700900123")

        val result = discovery().run(addressBook, SELF) as DiscoveryRunResult.Done

        val expected = listOf(DiscoveredContact(PEER, e164s[42]))
        assertEquals(expected, result.contacts, "contacts ${result.contacts.map { it.aci }}")
    }

    @Test
    fun `a 429 waits its retryAfter once and retries the same batch`() {
        // The server allows one lookup a minute while the client paces for two: the second batch draws a 429.
        val strict = FakeDiscoveryServer({ now }, lookupsPerWindow = 1)
        strict.register(PEER, e164s[1_500])

        val result = discovery(strict.transport(SELF)).run(addressBook.take(2_000), SELF) as DiscoveryRunResult.Done

        val sizes = strict.lookupCalls.map { hashesOf(it.request).size }
        assertEquals(listOf(1_000, 1_000, 1_000), sizes, "lookups (the second batch retried once)")
        assertEquals(hashesOf(strict.lookupCalls[1].request), hashesOf(strict.lookupCalls[2].request), "retried batch")
        assertEquals(listOf(DiscoveredContact(PEER, e164s[1_500])), result.contacts, "contacts")
        assertTrue(result.complete, "the run did not complete")
    }

    @Test
    fun `a second 429, or one asking for the daily budget, ends the run with what it has`() {
        val transport = ScriptedTransport(PEPPER_OK, 200 to """{"matches":[]}""", LIMITED_5S, LIMITED_5S)
        val partial = discovery(transport).run(addressBook.take(2_000), SELF)

        assertEquals(DiscoveryRunResult.Done(emptyList(), complete = false), partial, "run -> $partial")
        assertEquals(4, transport.requests.size, "requests: pepper, batch 1, batch 2, its one retry")

        val daily = ScriptedTransport(PEPPER_OK, 429 to """{"error":{"code":"RATE_LIMITED"},"retryAfter":36000}""")
        val stopped = discovery(daily).run(addressBook.take(10), SELF)
        assertEquals(DiscoveryRunResult.Done(emptyList(), complete = false), stopped, "daily budget -> $stopped")
        assertEquals(2, daily.requests.size, "a day-long retryAfter was waited out")
    }

    @Test
    fun `no usable number means no request at all`() {
        val transport = ScriptedTransport()

        val result = discovery(transport).run(listOf("call me", "12"), SELF)

        assertEquals(DiscoveryRunResult.Done(emptyList(), complete = true), result, "run -> $result")
        assertTrue(transport.requests.isEmpty(), "requests ${transport.requests}")
    }

    /** Answers each request with the next scripted reply. */
    private class ScriptedTransport(
        vararg replies: Pair<Int, String>,
    ) : HttpTransport {
        private val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            val reply = checkNotNull(queue.removeFirstOrNull()) { "unscripted request $request" }
            return HttpResponse(reply.first, reply.second)
        }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val HIDDEN = "11111111-2222-4333-8444-555555555555"
        const val STRANGER = "99999999-8888-4777-8666-555555555555"
        val PEPPER_OK = 200 to """{"pepper":"dGVzdC1wZXBwZXI="}"""
        val LIMITED_5S = 429 to """{"error":{"code":"RATE_LIMITED"},"retryAfter":5}"""
    }
}
