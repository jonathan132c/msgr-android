package app.msgr.core.groups

import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport

/** Records every request and answers them from [replies] in order (an empty script answers 500). */
class RecordingTransport(
    vararg replies: HttpResponse,
) : HttpTransport {
    private val script = ArrayDeque(replies.toList())

    /** Every request, in order. */
    val requests = mutableListOf<HttpRequest>()

    override fun execute(request: HttpRequest): HttpResponse {
        requests += request
        return script.removeFirstOrNull() ?: HttpResponse(500, "{}")
    }
}
