package app.msgr.core.registration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.io.IOException

/** PUT/DELETE /accounts/registration-lock: method, path, auth, exact body and status mapping (MSGR-3.8-ANDROID). */
class RegistrationLockClientTest {
    /** Answers every request with [status] (or throws when null) and records what it was sent. */
    private class FakeTransport(
        private val status: Int?,
    ) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return HttpResponse(status ?: throw IOException("offline"), "{}")
        }
    }

    @Test
    fun `setPin sends one authenticated PUT with exactly the pin body`() {
        val transport = FakeTransport(204)

        val result = DefaultRegistrationLockClient(transport).setPin("2468")

        assertEquals(RegistrationLockResult.Success, result, "setPin returned $result")
        assertEquals(
            listOf(HttpRequest(HttpMethod.PUT, "/accounts/registration-lock", """{"pin":"2468"}""", true)),
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `clear sends one authenticated DELETE with no body`() {
        val transport = FakeTransport(200)

        val result = DefaultRegistrationLockClient(transport).clear()

        assertEquals(RegistrationLockResult.Success, result, "clear returned $result")
        assertEquals(
            listOf(HttpRequest(HttpMethod.DELETE, "/accounts/registration-lock", null, true)),
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `statuses map to typed results and an IOException is NetworkUnavailable`() {
        val cases =
            mapOf(
                200 to RegistrationLockResult.Success,
                204 to RegistrationLockResult.Success,
                401 to RegistrationLockResult.Unauthorized,
                429 to RegistrationLockResult.RateLimited,
                500 to RegistrationLockResult.Unexpected(500),
                422 to RegistrationLockResult.Unexpected(422),
            )
        cases.forEach { (status, expected) ->
            val put = DefaultRegistrationLockClient(FakeTransport(status)).setPin("1234")
            val delete = DefaultRegistrationLockClient(FakeTransport(status)).clear()
            assertEquals(expected, put, "PUT $status -> $put")
            assertEquals(expected, delete, "DELETE $status -> $delete")
        }
        val offline = DefaultRegistrationLockClient(FakeTransport(null)).setPin("1234")
        assertEquals(RegistrationLockResult.NetworkUnavailable, offline, "offline -> $offline")
    }

    @Test
    fun `no result ever carries the PIN`() {
        val results =
            listOf(200, 401, 429, 500).map { DefaultRegistrationLockClient(FakeTransport(it)).setPin("97531") }
        results.forEach { assertFalse(it.toString().contains("97531"), "PIN in result $it") }
    }

    @Test
    fun `the PIN rule is 4 to 8 digits typed twice identically`() {
        val cases =
            listOf(
                Triple("2468", "2468", PinCheck.Ok),
                Triple("12345678", "12345678", PinCheck.Ok),
                Triple("123", "123", PinCheck.TooShort),
                Triple("", "", PinCheck.TooShort),
                Triple("123456789", "123456789", PinCheck.TooLong),
                Triple("12a4", "12a4", PinCheck.NotDigits),
                Triple("١٢٣٤", "١٢٣٤", PinCheck.NotDigits),
                Triple("2468", "2469", PinCheck.Mismatch),
            )
        cases.forEach { (first, second, expected) ->
            val actual = RegistrationLockPin.check(first, second)
            assertEquals(expected, actual, "check(len ${first.length}, len ${second.length}) -> $actual")
        }
    }
}
