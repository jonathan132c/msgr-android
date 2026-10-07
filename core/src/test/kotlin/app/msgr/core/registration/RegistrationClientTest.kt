package app.msgr.core.registration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Base64

class RegistrationClientTest {
    /** Answers each (method, path) from a script, in order, and records every request it was sent. */
    private class FakeTransport(
        vararg script: Pair<String, HttpResponse>,
    ) : HttpTransport {
        private val replies = script.toMutableList()
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            val key = "${request.method} ${request.path}"
            val index = replies.indexOfFirst { it.first == key }
            if (index < 0) throw IOException("no scripted reply for $key")
            return replies.removeAt(index).second
        }
    }

    private val sessionId = "6f1c1f9e-8d1a-4c47-9a35-0d3b2c9e1a11"
    private val servedAci = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"

    // 33 bytes: libsignal's serialized Curve25519 public key (type byte 0x05 + 32 key bytes).
    private val identityKey = ByteArray(IDENTITY_KEY_BYTES) { if (it == 0) 0x05 else it.toByte() }
    private val identityKeyB64 = Base64.getEncoder().encodeToString(identityKey)
    private val password = "pT0p-Secret_DevicePassword-32bytes-b64url-xx"
    private val device =
        NewDevice(identityKey = identityKey, registrationId = 4242, name = "Pixel 8", password = password)

    private fun ok(body: String) = HttpResponse(200, body)

    private fun happyTransport() = FakeTransport(
        "POST /registration/session" to ok("""{"sessionId":"$sessionId","nextCodeAt":1700000060000}"""),
        "POST /registration/session/$sessionId/code" to ok("""{"nextCodeAt":1700000120000}"""),
        "PUT /registration/session/$sessionId/verify" to ok("""{"verified":true}"""),
        "POST /registration" to ok("""{"aci":"$servedAci","deviceId":1}"""),
    )

    private fun registerBody(lock: String = ""): String {
        val head = """{"sessionId":"$sessionId","identityKey":"$identityKeyB64","registrationId":4242,"""
        return head + """"device":{"name":"Pixel 8","password":"$password"}$lock}"""
    }

    @Test
    fun `the four routes send exactly the wire-contract bodies and registration yields device 1`() {
        val transport = happyTransport()
        val client = DefaultRegistrationClient(transport)

        val session = client.createSession("+15551234567")
        assertEquals(
            RegistrationResult.Success(RegistrationSession(sessionId, 1700000060000)),
            session,
            "createSession returned $session",
        )
        val code = client.requestCode(sessionId)
        assertEquals(RegistrationResult.Success(CodeRequested(1700000120000)), code, "requestCode returned $code")
        val verified = client.verifyCode(sessionId, "123456")
        assertEquals(RegistrationResult.Success(Verified), verified, "verifyCode returned $verified")
        val registered = client.register(sessionId, device)

        val expected =
            listOf(
                HttpRequest(HttpMethod.POST, "/registration/session", """{"number":"+15551234567"}""", false),
                HttpRequest(HttpMethod.POST, "/registration/session/$sessionId/code", """{"transport":"sms"}""", false),
                HttpRequest(HttpMethod.PUT, "/registration/session/$sessionId/verify", """{"code":"123456"}""", false),
                HttpRequest(HttpMethod.POST, "/registration", registerBody(), false),
            )
        assertEquals(expected, transport.requests, "requests sent: ${transport.requests}")
        val registerJson = transport.requests.last().jsonBody.orEmpty()
        assertFalse(registerJson.contains("registrationLock"), "registrationLock must be absent: $registerJson")

        assertTrue(registered is RegistrationResult.Success, "register returned $registered")
        val credentials = (registered as RegistrationResult.Success).value
        assertEquals(servedAci, credentials.aci, "aci was ${credentials.aci}")
        assertEquals(1, credentials.deviceId, "deviceId was ${credentials.deviceId}")
        assertEquals(DeviceCredentials(aci = servedAci, deviceId = 1, password = password), credentials)
    }

    @Test
    fun `a 423 is RegistrationLocked and the PIN retry encodes registrationLock`() {
        val transport =
            FakeTransport(
                "POST /registration" to
                    HttpResponse(
                        423,
                        """{"error":{"code":"REGISTRATION_LOCKED","message":"locked","requestId":"r1"},""" +
                            """"timeRemaining":86400000}""",
                    ),
                "POST /registration" to ok("""{"aci":"$servedAci","deviceId":1}"""),
            )
        val client = DefaultRegistrationClient(transport)

        val locked = client.register(sessionId, device)
        assertEquals(RegistrationFailure.RegistrationLocked(86400000), locked, "first register returned $locked")

        val retried = client.register(sessionId, device, registrationLockPin = "1234")
        val retryBody = transport.requests.last().jsonBody.orEmpty()
        assertEquals(registerBody(lock = ""","registrationLock":{"pin":"1234"}"""), retryBody, "retry body: $retryBody")
        assertTrue(retryBody.contains(""""registrationLock":{"pin":"1234"}"""), "retry body: $retryBody")
        assertTrue(retried is RegistrationResult.Success, "retry returned $retried")
    }

    @Test
    fun `refusal statuses map to their typed failures`() {
        val error = """{"error":{"code":"X","message":"m","requestId":"r"}}"""
        val cases =
            listOf(
                HttpResponse(429, """{"error":{"code":"R","message":"m","requestId":"r"},"retryAfter":60}""") to
                    RegistrationFailure.RateLimited(60),
                HttpResponse(410, error) to RegistrationFailure.SessionBurned,
                HttpResponse(409, error) to RegistrationFailure.Conflict,
                HttpResponse(404, error) to RegistrationFailure.SessionNotFound,
                HttpResponse(502, error) to RegistrationFailure.Unexpected(502),
                HttpResponse(200, "not json") to RegistrationFailure.Unexpected(200),
            )
        cases.forEach { (response, expected) ->
            val route = "POST /registration/session/$sessionId/code"
            val client = DefaultRegistrationClient(FakeTransport(route to response))
            val actual = client.requestCode(sessionId)
            assertEquals(expected, actual, "status ${response.status} mapped to $actual")
        }
    }

    @Test
    fun `a 403 on verify is an incorrect code and a transport failure is NetworkUnavailable`() {
        val wrong =
            DefaultRegistrationClient(
                FakeTransport("PUT /registration/session/$sessionId/verify" to HttpResponse(403, "{}")),
            ).verifyCode(sessionId, "000000")
        assertEquals(RegistrationFailure.IncorrectCode, wrong, "403 verify mapped to $wrong")

        val offline = DefaultRegistrationClient(FakeTransport()).createSession("+15551234567")
        assertEquals(RegistrationFailure.NetworkUnavailable, offline, "IOException mapped to $offline")
    }

    @Test
    fun `basicAuthHeader is Basic base64 of aci dot deviceId colon password and toString hides secrets`() {
        val credentials = DeviceCredentials(aci = servedAci, deviceId = 1, password = password)
        val expected = "Basic " + Base64.getEncoder().encodeToString("$servedAci.1:$password".toByteArray())
        assertEquals(expected, credentials.basicAuthHeader())
        val printed = credentials.toString()
        assertFalse(printed.contains(password) || printed.contains(servedAci), "toString leaked: $printed")
    }

    private companion object {
        const val IDENTITY_KEY_BYTES = 33
    }
}
