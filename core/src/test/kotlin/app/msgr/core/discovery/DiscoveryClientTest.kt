package app.msgr.core.discovery

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** The discovery routes' exact wire (MSGR-2.8-ANDROID AC3: byNumber is a JSON boolean) and status mapping. */
class DiscoveryClientTest {
    private class FakeTransport(
        vararg replies: Pair<Int, String>?,
    ) : HttpTransport {
        private val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            check(queue.isNotEmpty()) { "unscripted request $request" }
            val reply = queue.removeFirst() ?: throw IOException("offline")
            return HttpResponse(reply.first, reply.second)
        }
    }

    @Test
    fun `find-by-number off sends exactly byNumber false as a JSON boolean, authenticated`() {
        val transport = FakeTransport(204 to "", 204 to "")
        val client = DefaultDiscoveryClient(transport)

        val off = client.setDiscoverability(byNumber = false)
        val on = client.setDiscoverability(byNumber = true)

        assertEquals(DiscoveryResult.Success(Unit), off, "off -> $off")
        assertEquals(DiscoveryResult.Success(Unit), on, "on -> $on")
        assertEquals(
            listOf(
                HttpRequest(HttpMethod.PUT, "/accounts/discoverability", """{"byNumber":false}""", true),
                HttpRequest(HttpMethod.PUT, "/accounts/discoverability", """{"byNumber":true}""", true),
            ),
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `the pepper and a lookup use the server's shapes`() {
        val hash = "woLS2rSP+j1AOj28iEc9tnP9P5Ko/HofxG1xxb8x9pU="
        val transport =
            FakeTransport(
                200 to """{"pepper":"dGVzdC1wZXBwZXI="}""",
                200 to """{"matches":[{"numberHash":"$hash","aci":"$PEER"}]}""",
            )
        val client = DefaultDiscoveryClient(transport)

        assertEquals(DiscoveryResult.Success("dGVzdC1wZXBwZXI="), client.pepper(), "pepper")
        val matches = client.lookup(listOf(hash))

        assertEquals(DiscoveryResult.Success(listOf(DiscoveryMatch(hash, PEER))), matches, "lookup -> $matches")
        assertEquals(
            listOf(
                HttpRequest(HttpMethod.GET, "/discovery/pepper", null, true),
                HttpRequest(HttpMethod.POST, "/discovery/numbers", """{"hashes":["$hash"]}""", true),
            ),
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `more than 1,000 hashes, or none, is refused with no request`() {
        val transport = FakeTransport()
        val client = DefaultDiscoveryClient(transport)

        assertEquals(DiscoveryFailure.TooManyHashes, client.lookup(List(1_001) { "h$it" }), "1,001 hashes")
        assertEquals(DiscoveryFailure.TooManyHashes, client.lookup(emptyList()), "no hashes")
        assertTrue(transport.requests.isEmpty(), "requests ${transport.requests}")
    }

    @Test
    fun `a 429 carries the server's retryAfter, and other failures map to types`() {
        val limited = 429 to """{"error":{"code":"RATE_LIMITED","message":"too many requests"},"retryAfter":17}"""
        val cases =
            listOf(
                limited to DiscoveryFailure.RateLimited(17),
                (429 to "{}") to DiscoveryFailure.RateLimited(60),
                (401 to "{}") to DiscoveryFailure.Unauthorized,
                (400 to "{}") to DiscoveryFailure.Rejected(400),
                (200 to "not json") to DiscoveryFailure.InvalidResponse,
                null to DiscoveryFailure.NetworkUnavailable,
            )

        cases.forEach { (reply, expected) ->
            val result = DefaultDiscoveryClient(FakeTransport(reply)).lookup(listOf("h"))
            assertEquals(expected, result, "reply $reply -> $result")
        }
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
