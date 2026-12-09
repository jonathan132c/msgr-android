package app.msgr.core.profile

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** The profile routes over a scripted transport: exact wire snapshots, shape checks before use, status mapping. */
class ProfileClientTest {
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
    fun `put sends exactly the two ciphertexts and the avatar key, authenticated, and nothing else`() {
        val transport = FakeTransport(204 to "", 204 to "")
        val client = DefaultProfileClient(transport, SELF)

        val withAvatar = client.put(ProfileUpload(byteArrayOf(1, 2, 3), byteArrayOf(4), AVATAR_KEY))
        val without = client.put(ProfileUpload(byteArrayOf(1, 2, 3), byteArrayOf(4), null))

        assertEquals(ProfileResult.Success(Unit), withAvatar, "put returned $withAvatar")
        assertEquals(ProfileResult.Success(Unit), without, "put returned $without")
        val expected =
            listOf(
                HttpRequest(
                    HttpMethod.PUT,
                    "/profile",
                    """{"nameCiphertext":"AQID","aboutCiphertext":"BA==","avatarKey":"$AVATAR_KEY"}""",
                    true,
                ),
                HttpRequest(HttpMethod.PUT, "/profile", """{"nameCiphertext":"AQID","aboutCiphertext":"BA=="}""", true),
            )
        assertEquals(expected, transport.requests, "requests ${transport.requests}")
    }

    /** MSGR-33.6-ANDROID: flagsCiphertext is one more optional key; omitted, never a null literal. */
    @Test
    fun `put sends flagsCiphertext as standard base64 only when given and never as null`() {
        val transport = FakeTransport(204 to "", 204 to "", 204 to "")
        val client = DefaultProfileClient(transport, SELF)

        client.put(ProfileUpload(byteArrayOf(1, 2, 3), byteArrayOf(4), null, byteArrayOf(5, 6)))
        client.put(ProfileUpload(byteArrayOf(1, 2, 3), byteArrayOf(4), AVATAR_KEY, byteArrayOf(5, 6)))
        client.put(ProfileUpload(byteArrayOf(1, 2, 3), byteArrayOf(4), null, null))

        val bodies = transport.requests.map { checkNotNull(it.jsonBody) }
        assertEquals("""{"nameCiphertext":"AQID","aboutCiphertext":"BA==","flagsCiphertext":"BQY="}""", bodies[0])
        val withBoth =
            """{"nameCiphertext":"AQID","aboutCiphertext":"BA==","avatarKey":"$AVATAR_KEY","flagsCiphertext":"BQY="}"""
        assertEquals(withBoth, bodies[1], "avatar and flags together")
        assertEquals(setOf("nameCiphertext", "aboutCiphertext"), keysOf(bodies[2]), "flags omitted: ${bodies[2]}")
        assertTrue("null" !in bodies[2], "a null literal was sent: ${bodies[2]}")
    }

    @Test
    fun `get returns the flags ciphertext when served, null when absent and an empty array when malformed`() {
        fun reply(flagsValue: String? = null): String {
            val flags = flagsValue?.let { ",\"flagsCiphertext\":\"$it\"" }.orEmpty()
            return "{\"nameCiphertext\":\"AQID\",\"aboutCiphertext\":\"BA==\",\"identityKey\":\"BQ==\"$flags}"
        }
        val client =
            DefaultProfileClient(
                FakeTransport(200 to reply("BQY="), 200 to reply(), 200 to reply("!!not base64"), 200 to reply("")),
                SELF,
            )

        val fetched = List(4) { (client.get(PEER) as ProfileResult.Success).value }

        assertArrayEquals(byteArrayOf(5, 6), fetched[0]?.flagsCiphertext, "served flags")
        assertEquals(null, fetched[1]?.flagsCiphertext, "an absent flags field")
        assertArrayEquals(ByteArray(0), fetched[2]?.flagsCiphertext, "malformed base64 must not be InvalidResponse")
        assertArrayEquals(ByteArray(0), fetched[3]?.flagsCiphertext, "an empty flags string")
        assertArrayEquals(byteArrayOf(1, 2, 3), fetched[2]?.nameCiphertext, "a bad flags field hid the name")
    }

    @Test
    fun `get lower-cases the aci, decodes the ciphertexts and treats 404 as no profile`() {
        val body = """{"nameCiphertext":"AQID","aboutCiphertext":"BA==","identityKey":"BQ==",""" +
            """"avatarUrl":"https://o.test/a"}"""
        val transport = FakeTransport(200 to body, 404 to """{"error":{"code":"NOT_FOUND"}}""")
        val client = DefaultProfileClient(transport, SELF)

        val found = (client.get(PEER.uppercase()) as ProfileResult.Success).value
        val missing = client.get(PEER)

        assertArrayEquals(byteArrayOf(1, 2, 3), found?.nameCiphertext, "name ciphertext")
        assertArrayEquals(byteArrayOf(4), found?.aboutCiphertext, "about ciphertext")
        assertEquals("https://o.test/a", found?.avatarUrl, "avatar url")
        assertEquals(ProfileResult.Success(null), missing, "404 returned $missing")
        assertEquals(
            List(2) { HttpRequest(HttpMethod.GET, "/profile/$PEER", null, true) },
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `an aci that is not a UUID is refused before any request`() {
        listOf("../accounts", "", "not-an-aci", "$PEER/x").forEach { aci ->
            val transport = FakeTransport()

            val result = DefaultProfileClient(transport, SELF).get(aci)

            assertEquals(ProfileFailure.InvalidAci, result, "get('$aci') -> $result")
            assertTrue(transport.requests.isEmpty(), "get('$aci') sent ${transport.requests}")
        }
    }

    @Test
    fun `a profile reply with a non-https avatar or bad base64 is InvalidResponse`() {
        val replies =
            listOf(
                """{"nameCiphertext":"AQID","aboutCiphertext":"BA==","identityKey":"BQ==",""" +
                    """"avatarUrl":"http://o.test/a"}""",
                """{"nameCiphertext":"!!","aboutCiphertext":"BA==","identityKey":"BQ=="}""",
                """{"aboutCiphertext":"BA=="}""",
                "not json",
            )
        replies.forEach { body ->
            val result = DefaultProfileClient(FakeTransport(200 to body), SELF).get(PEER)

            assertEquals(ProfileFailure.InvalidResponse, result, "reply $body -> $result")
        }
    }

    @Test
    fun `upload-url sends the ciphertext length and accepts only our own https slot of that length`() {
        val good = slot("avatars/$SELF/${"A".repeat(22)}", "https://o.test/put", 157)
        val transport = FakeTransport(200 to good)

        val result = DefaultProfileClient(transport, SELF).avatarUploadUrl(157)

        val value = (result as ProfileResult.Success).value
        assertEquals("avatars/$SELF/${"A".repeat(22)}", value.avatarKey, "avatar key")
        assertEquals(mapOf("content-length" to "157"), value.uploadHeaders, "headers")
        assertEquals(
            listOf(HttpRequest(HttpMethod.POST, "/profile/avatar/upload-url", """{"contentLength":157}""", true)),
            transport.requests,
            "requests",
        )
        val bad =
            listOf(
                slot("avatars/$PEER/${"A".repeat(22)}", "https://o.test/put", 157),
                slot("avatars/$SELF/short", "https://o.test/put", 157),
                slot("avatars/$SELF/${"A".repeat(22)}", "http://o.test/put", 157),
                slot("avatars/$SELF/${"A".repeat(22)}", "https://o.test/put", 158),
            )
        bad.forEach { body ->
            val refused = DefaultProfileClient(FakeTransport(200 to body), SELF).avatarUploadUrl(157)
            assertEquals(ProfileFailure.InvalidResponse, refused, "slot $body -> $refused")
        }
    }

    @Test
    fun `statuses map to typed failures and no response is NetworkUnavailable`() {
        val cases =
            mapOf(
                401 to ProfileFailure.Unauthorized,
                429 to ProfileFailure.RateLimited,
                500 to ProfileFailure.Rejected(500),
            )
        cases.forEach { (status, expected) ->
            val client = DefaultProfileClient(FakeTransport(status to "{}"), SELF)
            val result = client.put(ProfileUpload(byteArrayOf(1), byteArrayOf(1), null))
            assertEquals(expected, result, "status $status -> $result")
        }
        val offline = DefaultProfileClient(FakeTransport(null), SELF).get(PEER)
        assertEquals(ProfileFailure.NetworkUnavailable, offline, "offline -> $offline")
    }

    private fun keysOf(json: String): Set<String> = (Json.parseToJsonElement(json) as JsonObject).keys

    private fun slot(
        key: String,
        url: String,
        length: Int,
    ): String = """{"avatarKey":"$key","uploadUrl":"$url","uploadHeaders":{"content-length":"$length"}}"""

    private companion object {
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val AVATAR_KEY = "avatars/$SELF/AAAAAAAAAAAAAAAAAAAAAA"
    }
}
