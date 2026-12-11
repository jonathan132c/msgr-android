package app.msgr.core.config

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.io.IOException

/** MSGR-31.7-ANDROID: GET /config over a recording fake transport — the wire shape, typed failures, event-only logs. */
class ConfigClientTest {
    private val requests = mutableListOf<HttpRequest>()
    private var reply: () -> HttpResponse = { HttpResponse(200, ON) }
    private val logger = RecordingLogger()
    private val client =
        ConfigClient(
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse {
                    requests += request
                    return reply()
                }
            },
            logger,
        )

    private fun answer(
        status: Int,
        body: String,
    ) {
        reply = { HttpResponse(status, body) }
    }

    @Test
    fun `one authenticated GET config with no body, and hdDefault true reads as true`() {
        assertEquals(ConfigResult.Success(MediaConfig(true)), client.fetch(), "the result for hdDefault true")

        assertEquals(
            listOf(HttpRequest(HttpMethod.GET, "/config", jsonBody = null, authenticated = true)),
            requests,
            "the requests made",
        )
    }

    @Test
    fun `hdDefault false reads as false and unknown keys are tolerated`() {
        answer(200, """{"media":{"hdDefault":false,"maxEdge":2048},"other":{"x":1}}""")

        assertEquals(ConfigResult.Success(MediaConfig(false)), client.fetch(), "the result for hdDefault false")
    }

    @Test
    fun `a reply outside the contract is InvalidResponse and logs the event only`() {
        listOf(
            "not json",
            "[]",
            "{}",
            """{"media":{}}""",
            """{"media":[]}""",
            """{"media":{"hdDefault":"true"}}""",
            """{"media":{"hdDefault":1}}""",
            """{"media":{"hdDefault":null}}""",
        ).forEach { body ->
            logger.events.clear()
            answer(200, body)

            assertEquals(ConfigFailure.InvalidResponse, client.fetch(), "result for body $body")
            assertEquals(listOf("msgr.config/config_fetch_failed"), logger.events, "log lines for body $body")
        }
    }

    @Test
    fun `401, another status and a transport error are each their own typed failure`() {
        answer(401, "{}")
        assertEquals(ConfigFailure.Unauthorized, client.fetch(), "401")
        answer(500, """{"media":{"hdDefault":true}}""")
        assertEquals(ConfigFailure.Rejected(500), client.fetch(), "500 with a valid-looking body")
        reply = { throw IOException("no route to host") }
        assertEquals(ConfigFailure.NetworkUnavailable, client.fetch(), "an IOException")
    }

    @Test
    fun `a failure logs only the event name, never the reply or the exception message`() {
        answer(500, "SECRET-BODY-CAPTION")

        client.fetch()
        reply = { throw IOException("SECRET-MESSAGE") }
        client.fetch()

        assertEquals(List(2) { "msgr.config/config_fetch_failed" }, logger.events, "log lines")
        assertFalse(logger.events.any { "SECRET" in it }, "log lines carry nothing from the reply: ${logger.events}")
    }

    @Test
    fun `a success logs nothing`() {
        client.fetch()

        assertEquals(emptyList<String>(), logger.events, "log lines after a success")
    }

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

    private companion object {
        const val ON = """{"media":{"hdDefault":true}}"""
    }
}
