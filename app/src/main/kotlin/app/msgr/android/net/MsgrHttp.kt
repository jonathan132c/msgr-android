package app.msgr.android.net

import androidx.annotation.VisibleForTesting
import app.msgr.android.BuildConfig
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * The app's ONE HTTP client: every msgr API call goes through this object's OkHttpClient, against
 * `BuildConfig.MSGR_BASE_URL + "/v1"`. There is deliberately no interceptor at all — in particular no
 * HttpLoggingInterceptor — so no request or response body (number, code, PIN, password) can reach a log.
 */
object MsgrHttp : HttpTransport {
    private const val API_VERSION_PATH = "/v1"
    private const val TIMEOUT_SECONDS = 30L
    private const val AUTHORIZATION = "Authorization"
    private const val WEBSOCKET_PATH = "/websocket"
    private const val HTTPS = "https://"
    private const val WSS = "wss://"

    /** Client pings on the live socket (MSGR-3.7-ANDROID), so a dead connection is noticed between server pings. */
    private const val PING_INTERVAL_SECONDS = 25L
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private class Endpoint(
        val baseUrl: String,
        val client: OkHttpClient,
    )

    private fun productionEndpoint(): Endpoint = Endpoint(BuildConfig.MSGR_BASE_URL + API_VERSION_PATH, newClient())

    @Volatile
    private var endpoint: Endpoint? = null

    @Volatile
    private var authHeader: () -> String? = { null }

    private fun current(): Endpoint = endpoint ?: synchronized(this) {
        endpoint ?: productionEndpoint().also { endpoint = it }
    }

    /**
     * Supplies the `Authorization` value attached to every request with `authenticated = true` (the device's
     * DeviceCredentials.basicAuthHeader()); a request is refused rather than sent unauthenticated when it is null.
     */
    fun setAuthHeaderSupplier(supplier: () -> String?) {
        authHeader = supplier
    }

    override fun execute(request: HttpRequest): HttpResponse {
        val target = current()
        val builder = Request.Builder().url(target.baseUrl + request.path)
        // A bodiless POST (MSGR-6.2-ANDROID: invite-link, join) carries no Content-Type at all: Fastify refuses an
        // empty body declared as application/json with a 400.
        val body = request.jsonBody?.toRequestBody(JSON) ?: ByteArray(0).toRequestBody(null)
        when (request.method) {
            HttpMethod.GET -> builder.get()
            HttpMethod.POST -> builder.post(body)
            HttpMethod.PUT -> builder.put(body)
            HttpMethod.PATCH -> builder.patch(body)
            HttpMethod.DELETE -> if (request.jsonBody == null) builder.delete() else builder.delete(body)
        }
        // MSGR-9.2-ANDROID: the backup routes' signature headers, sent as given. Never an Authorization header — that
        // is only ever the device credential below, and a backup request (authenticated = false) carries none.
        request.headers.filterKeys { !it.equals(AUTHORIZATION, ignoreCase = true) }.forEach { (name, value) ->
            builder.header(name, value)
        }
        if (request.authenticated) {
            val header = authHeader() ?: throw IOException("no device credential for an authenticated request")
            builder.header(AUTHORIZATION, header)
        }
        target.client.newCall(builder.build()).execute().use { response ->
            return HttpResponse(status = response.code, body = response.body?.string().orEmpty())
        }
    }

    /**
     * The one OkHttpClient. MSGR-5.4-ANDROID's object-store transfers (MsgrBlobs) run on it, so they share its TLS
     * trust — [overrideForTest]'s included — and its no-interceptor rule. It carries no credential of its own: the msgr
     * Authorization header is only ever added per request by [execute] and [newWebSocket].
     */
    internal fun client(): OkHttpClient = current().client

    /**
     * The live-delivery socket's URL (MSGR-3.7-ANDROID): the current base URL (`https://<host>/v1`) with its scheme
     * swapped for wss and `/websocket` appended. Refuses anything that is not https, so the socket can never be
     * cleartext either.
     */
    fun webSocketUrl(): String {
        val base = current().baseUrl
        require(base.startsWith(HTTPS)) { "the msgr base URL is not https" }
        return WSS + base.removePrefix(HTTPS) + WEBSOCKET_PATH
    }

    /**
     * Opens the live-delivery socket on THIS client (same TLS trust, including [overrideForTest]'s; still no
     * interceptor, so no frame can reach a log) with the device's Basic credential on the upgrade. Throws
     * [IOException] when there is no credential, like an authenticated [execute].
     */
    fun newWebSocket(listener: WebSocketListener): WebSocket {
        val target = current()
        val header = authHeader() ?: throw IOException("no device credential for the websocket upgrade")
        val request = Request.Builder().url(webSocketUrl()).header(AUTHORIZATION, header).build()
        val client = target.client.newBuilder().pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS).build()
        return client.newWebSocket(request, listener)
    }

    /**
     * Test-only: points this same client at [baseUrl] (already including any path prefix) trusting only the given
     * TLS material, so instrumented tests can serve HTTPS from a local MockWebServer. Cleartext stays refused by
     * network_security_config.xml for every host, so tests must use TLS too. Never called from main code.
     *
     * Written under the same lock as [current]'s lazy production endpoint: a background request that found no endpoint
     * between two tests builds the production client inside that lock, and an unlocked override written meanwhile was
     * overwritten by it — the whole next test then talked to the real server with its fixture credential, whose 401
     * on the live socket sent the UI to the re-register screen.
     */
    @VisibleForTesting
    fun overrideForTest(
        baseUrl: String,
        sslSocketFactory: SSLSocketFactory,
        trustManager: X509TrustManager,
    ) {
        val override = Endpoint(baseUrl, newClient { it.sslSocketFactory(sslSocketFactory, trustManager) })
        synchronized(this) { endpoint = override }
    }

    /** Test-only: drops any [overrideForTest] endpoint and the auth supplier. */
    @VisibleForTesting
    fun resetForTest() {
        synchronized(this) { endpoint = null }
        authHeader = { null }
    }

    private fun newClient(configure: (OkHttpClient.Builder) -> Unit = {}): OkHttpClient = OkHttpClient
        .Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .apply(configure)
        .build()
}
