package app.msgr.android.messaging

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConversationDisbandsTest {
    private val group = "88b51920-2473-4493-bf15-c9c3775ac53b"
    private val pending = HttpRequest(HttpMethod.GET, "/conversation-disbands", null, authenticated = true)
    private val delete = HttpRequest(HttpMethod.DELETE, "/groups/$group", null, authenticated = true)

    @Test
    fun `a relay without durable events never receives the group deletion`() {
        val relay = Relay(pendingStatus = 404, deleteStatus = 204)

        assertFalse(deleteGroupOnRelay(group, relay))
        assertEquals(listOf(pending), relay.requests)
    }

    @Test
    fun `a supported relay must confirm the group deletion`() {
        val forbidden = Relay(pendingStatus = 200, deleteStatus = 403)
        assertFalse(deleteGroupOnRelay(group, forbidden))
        assertEquals(listOf(pending, delete), forbidden.requests)

        val allowed = Relay(pendingStatus = 200, deleteStatus = 204)
        assertTrue(deleteGroupOnRelay(group, allowed))
        assertEquals(listOf(pending, delete), allowed.requests)
    }

    private class Relay(private val pendingStatus: Int, private val deleteStatus: Int) : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests.add(request)
            val status = if (request.method == HttpMethod.GET) pendingStatus else deleteStatus
            return HttpResponse(status, "")
        }
    }
}
