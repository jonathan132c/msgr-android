package app.msgr.core.registration

import java.io.IOException

/**
 * The one network seam :core talks through, so the registration wire contract is unit-tested on the JVM against a
 * fake while :app supplies the real OkHttp implementation (MsgrHttp) — :core never sees OkHttp or Android.
 */
interface HttpTransport {
    /**
     * Sends [request] and returns the server's status and body whatever the status; throws [IOException] only when
     * no HTTP response arrived at all. Blocking — callers run it off the main thread.
     */
    @Throws(IOException::class)
    fun execute(request: HttpRequest): HttpResponse
}

/** An HTTP verb the msgr API uses; PATCH since MSGR-6.2-ANDROID (PATCH /groups/{id}). */
enum class HttpMethod { GET, POST, PUT, PATCH, DELETE }

/**
 * One request to the msgr API. [path] is relative to the versioned base (e.g. "/registration/session"; the
 * transport prepends `<MSGR_BASE_URL>/v1`), and [authenticated] asks the transport to attach the device's Basic
 * credential — false for every registration route, which run before a credential exists.
 *
 * [headers] are extra request headers sent exactly as given (MSGR-9.2-ANDROID: the secure-backup routes' X-Backup-Id,
 * X-Backup-Timestamp and X-Backup-Signature, which travel with `authenticated = false` so no device credential ever
 * reaches a backup route). Empty for every other route.
 */
data class HttpRequest(
    val method: HttpMethod,
    val path: String,
    val jsonBody: String?,
    val authenticated: Boolean,
    val headers: Map<String, String> = emptyMap(),
)

/** The status and raw body of a response; the body is never logged anywhere. */
data class HttpResponse(
    val status: Int,
    val body: String,
)
