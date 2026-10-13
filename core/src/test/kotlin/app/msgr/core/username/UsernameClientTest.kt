package app.msgr.core.username

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

/** The username routes over a recording fake transport: exact bodies, paths, the 410 retry, status mapping. */
class UsernameClientTest {
    /** Answers each request with the next scripted reply (a status and body, or null for no response). */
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

    /** Records every log call as "tag/event". */
    private class RecordingLogger : Logger {
        val events = mutableListOf<String>()

        override fun info(tag: String, event: String) {
            events += "$tag/$event"
        }

        override fun warn(tag: String, event: String) {
            events += "$tag/$event"
        }

        override fun error(tag: String, event: String, throwable: Throwable) {
            events += "$tag/$event"
        }
    }

    private fun reserved(
        username: String,
        token: String,
    ): Pair<Int, String> = 200 to """{"username":"$username","reservationToken":"$token"}"""

    private val reserveRowan =
        HttpRequest(HttpMethod.PUT, "/accounts/username/reserve", """{"nickname":"rowan"}""", true)

    private fun confirmRequest(token: String): HttpRequest {
        val body = """{"reservationToken":"$token"}"""
        return HttpRequest(HttpMethod.PUT, "/accounts/username/confirm", body, true)
    }

    @Test
    fun `reserve folds the nickname and confirm sends exactly the returned token`() {
        val transport = FakeTransport(reserved("rowan.42", "t1"), 204 to "")
        val client = DefaultUsernameClient(transport)

        val reservation = client.reserve("Rowan")
        val expected = UsernameReservation(nickname = "rowan", username = "rowan.42", reservationToken = "t1")
        assertEquals(UsernameResult.Success(expected), reservation, "reserve returned $reservation")

        val confirmed = client.confirm(expected)

        assertEquals(UsernameResult.Success("rowan.42"), confirmed, "confirm returned $confirmed")
        assertEquals(listOf(reserveRowan, confirmRequest("t1")), transport.requests, "requests ${transport.requests}")
    }

    @Test
    fun `an invalid nickname is refused before any request`() {
        listOf("ro", "9abc", "rowan!", "", "   ", "a".repeat(33)).forEach { nickname ->
            val transport = FakeTransport()

            val result = DefaultUsernameClient(transport).reserve(nickname)

            assertEquals(UsernameFailure.InvalidNickname, result, "reserve('$nickname') -> $result")
            assertTrue(transport.requests.isEmpty(), "reserve('$nickname') sent ${transport.requests}")
        }
    }

    @Test
    fun `resolve trims, lower-cases and looks up the SHA-256 of the canonical username`() {
        val transport = FakeTransport(404 to """{"error":{"code":"NOT_FOUND"}}""")

        val result = DefaultUsernameClient(transport).resolve("Rowan.42 ")

        assertEquals(UsernameResult.Success(null), result, "resolve returned $result")
        val request = transport.requests.single()
        // HttpRequest.path is relative to the versioned base: MsgrHttp prepends "<MSGR_BASE_URL>/v1". The literal is
        // sha256("rowan.42") computed independently (shasum -a 256), matching the server's USERNAME_HASH_PATTERN.
        assertEquals(
            "/v1/accounts/username/d3e787bc27943e4fbb40b9a5360b1fc182c9d455747cb6dc7f443fbadc096db8",
            "/v1" + request.path,
            "path ${request.path}",
        )
        assertEquals(HttpRequest(HttpMethod.GET, request.path, null, true), request, "request $request")
    }

    @Test
    fun `resolve returns the aci of a 200`() {
        val aci = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"
        val result = DefaultUsernameClient(FakeTransport(200 to """{"aci":"${aci.uppercase()}"}""")).resolve("rowan.42")

        assertEquals(UsernameResult.Success(aci), result, "resolve returned $result")
    }

    @Test
    fun `resolve refuses a 200 whose aci is not a UUID`() {
        listOf("""{"aci":"not-a-uuid"}""", """{"aci":""}""", "{}", "garbage").forEach { body ->
            val result = DefaultUsernameClient(FakeTransport(200 to body)).resolve("rowan.42")
            assertEquals(UsernameFailure.Unexpected(200), result, "body $body -> $result")
        }
    }

    @Test
    fun `resolve of something that is not nickname dot NN answers nobody without a request`() {
        listOf("bob", "rowan.4", "rowan.420", "ro.42", "@rowan.42").forEach { input ->
            val transport = FakeTransport()

            val result = DefaultUsernameClient(transport).resolve(input)

            assertEquals(UsernameResult.Success(null), result, "resolve('$input') -> $result")
            assertTrue(transport.requests.isEmpty(), "resolve('$input') sent ${transport.requests}")
        }
    }

    @Test
    fun `a 410 confirm re-reserves the same nickname once and confirms the new token`() {
        val transport =
            FakeTransport(410 to "{}", reserved("rowan.43", "t2"), 204 to "")
        val logger = RecordingLogger()
        val client = DefaultUsernameClient(transport, logger)

        val result = client.confirm(UsernameReservation("rowan", "rowan.42", "t1"))

        assertEquals(UsernameResult.Success("rowan.43"), result, "confirm returned $result")
        assertEquals(
            listOf(confirmRequest("t1"), reserveRowan, confirmRequest("t2")),
            transport.requests,
            "requests ${transport.requests}",
        )
        assertEquals(listOf("msgr.username/username_reservation_expired_retry"), logger.events, "log ${logger.events}")
    }

    @Test
    fun `two 410 confirms end in ReservationExpired after exactly two confirms`() {
        val transport = FakeTransport(410 to "{}", reserved("rowan.43", "t2"), 410 to "{}")

        val result = DefaultUsernameClient(transport).confirm(UsernameReservation("rowan", "rowan.42", "t1"))

        assertEquals(UsernameFailure.ReservationExpired, result, "confirm returned $result")
        val confirms = transport.requests.count { it.path == DefaultUsernameClient.CONFIRM_PATH }
        val reserves = transport.requests.count { it.path == DefaultUsernameClient.RESERVE_PATH }
        assertEquals(2, confirms, "confirms in ${transport.requests}")
        assertEquals(1, reserves, "reserves in ${transport.requests}")
    }

    @Test
    fun `a failed re-reserve after a 410 is returned as is`() {
        val transport = FakeTransport(410 to "{}", 409 to "{}")

        val result = DefaultUsernameClient(transport).confirm(UsernameReservation("rowan", "rowan.42", "t1"))

        assertEquals(UsernameFailure.NoDiscriminatorFree, result, "confirm returned $result")
        assertEquals(2, transport.requests.size, "requests ${transport.requests}")
    }

    @Test
    fun `delete sends one authenticated DELETE with no body`() {
        val transport = FakeTransport(204 to "")

        val result = DefaultUsernameClient(transport).delete()

        assertEquals(UsernameResult.Success(Unit), result, "delete returned $result")
        assertEquals(
            listOf(HttpRequest(HttpMethod.DELETE, "/accounts/username", null, true)),
            transport.requests,
            "requests ${transport.requests}",
        )
    }

    @Test
    fun `statuses map to typed failures and no response is NetworkUnavailable`() {
        val reserveCases =
            mapOf(
                409 to UsernameFailure.NoDiscriminatorFree,
                422 to UsernameFailure.InvalidNickname,
                401 to UsernameFailure.Unauthorized,
                429 to UsernameFailure.RateLimited,
                500 to UsernameFailure.Unexpected(500),
            )
        reserveCases.forEach { (status, expected) ->
            val actual = DefaultUsernameClient(FakeTransport(status to "{}")).reserve("rowan")
            assertEquals(expected, actual, "reserve $status -> $actual")
        }
        val resolveCases =
            mapOf(
                401 to UsernameFailure.Unauthorized,
                429 to UsernameFailure.RateLimited,
                500 to UsernameFailure.Unexpected(500),
            )
        resolveCases.forEach { (status, expected) ->
            val actual = DefaultUsernameClient(FakeTransport(status to "{}")).resolve("rowan.42")
            assertEquals(expected, actual, "resolve $status -> $actual")
        }
        val reservation = UsernameReservation("rowan", "rowan.42", "t1")
        val offline =
            listOf(
                DefaultUsernameClient(FakeTransport(null)).reserve("rowan"),
                DefaultUsernameClient(FakeTransport(null)).confirm(reservation),
                DefaultUsernameClient(FakeTransport(null)).delete(),
                DefaultUsernameClient(FakeTransport(null)).resolve("rowan.42"),
            )
        offline.forEach { assertEquals(UsernameFailure.NetworkUnavailable, it, "offline -> $it") }
        val badReserve = DefaultUsernameClient(FakeTransport(200 to """{"username":"x","reservationToken":"t"}"""))
        assertEquals(UsernameFailure.Unexpected(200), badReserve.reserve("rowan"), "malformed reserve reply")
    }

    @Test
    fun `the logger and the reservation's text never carry the nickname or the token`() {
        val logger = RecordingLogger()
        val transport = FakeTransport(410 to "{}", reserved("rowan.43", "secret-t2"), 410 to "{}")

        DefaultUsernameClient(transport, logger).confirm(UsernameReservation("rowan", "rowan.42", "secret-t1"))

        assertTrue(logger.events.isNotEmpty(), "nothing logged")
        logger.events.forEach { assertFalse(it.contains("rowan") || it.contains("secret"), "logged $it") }
        val text = UsernameReservation("rowan", "rowan.42", "secret-t1").toString()
        assertFalse(text.contains("secret"), "token in $text")
    }
}
