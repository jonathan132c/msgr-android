package app.msgr.core.blocks

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** MSGR-5.6-ANDROID: [DefaultBlocksClient] against MSGR-2.5-SERVER's block routes, over a scripted transport. */
class BlocksClientTest {
    /** Answers every request with [reply] and records it. */
    private class ScriptedTransport(
        private val reply: (HttpRequest) -> HttpResponse,
    ) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return reply(request)
        }
    }

    @Test
    fun `block and unblock are authenticated PUT and DELETE on the lowercased aci with no body`() {
        val transport = ScriptedTransport { HttpResponse(204, "") }
        val client = DefaultBlocksClient(transport)

        val blocked = client.block(UPPER)
        val unblocked = client.unblock(UPPER)

        assertEquals(BlocksResult.Success(Unit), blocked, "block")
        assertEquals(BlocksResult.Success(Unit), unblocked, "unblock")
        assertEquals(
            listOf(
                HttpRequest(HttpMethod.PUT, "/accounts/blocks/$ACI", null, authenticated = true),
                HttpRequest(HttpMethod.DELETE, "/accounts/blocks/$ACI", null, authenticated = true),
            ),
            transport.requests,
            "requests",
        )
    }

    @Test
    fun `list reads the server's blocks field, lowercased, oldest first`() {
        val transport = ScriptedTransport { HttpResponse(200, """{"blocks":["$UPPER","$OTHER"]}""") }

        val listed = DefaultBlocksClient(transport).list()

        assertEquals(BlocksResult.Success(listOf(ACI, OTHER)), listed, "list")
        assertEquals(HttpRequest(HttpMethod.GET, "/accounts/blocks", null, true), transport.requests.single(), "GET")
    }

    @Test
    fun `statuses and malformed replies map to typed failures, never exceptions`() {
        val cases =
            mapOf(
                409 to BlocksFailure.LimitReached,
                401 to BlocksFailure.Unauthorized,
                429 to BlocksFailure.RateLimited,
                500 to BlocksFailure.Rejected(500),
            )
        cases.forEach { (status, failure) ->
            val result = DefaultBlocksClient(ScriptedTransport { HttpResponse(status, "{}") }).block(ACI)
            assertEquals(failure, result, "block answered $status")
        }
        val offline = DefaultBlocksClient(ScriptedTransport { throw IOException("offline") })
        assertEquals(BlocksFailure.NetworkUnavailable, offline.block(ACI), "offline block")
        listOf("""{"blocked":[]}""", """{"blocks":["not-an-aci"]}""", "nope").forEach { body ->
            val listed = DefaultBlocksClient(ScriptedTransport { HttpResponse(200, body) }).list()
            assertEquals(BlocksFailure.InvalidResponse, listed, "list answered $body")
        }
    }

    @Test
    fun `an aci that is not a UUID never reaches a request path`() {
        val transport = ScriptedTransport { HttpResponse(204, "") }
        val client = DefaultBlocksClient(transport)

        val results = listOf("../keys", "$ACI/x", "").map { client.block(it) }

        assertEquals(List(3) { BlocksFailure.InvalidAci }, results, "results")
        assertTrue(transport.requests.isEmpty(), "requests sent: ${transport.requests}")
    }

    private companion object {
        const val ACI = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val UPPER = "2A1F6C0E-8D4B-4C3A-9E7F-5B6A1D2C3E4F"
        const val OTHER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
