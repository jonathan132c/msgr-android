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
        val body = request.jsonBody.orEmpty().toRequestBody(JSON)
        when (request.method) {
            HttpMethod.GET -> builder.get()
            HttpMethod.POST -> builder.post(body)
            HttpMethod.PUT -> builder.put(body)
            HttpMethod.DELETE -> if (request.jsonBody == null) builder.delete() else builder.delete(body)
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
     * Test-only: points this same client at [baseUrl] (already including any path prefix) trusting only the given
     * TLS material, so instrumented tests can serve HTTPS from a local MockWebServer. Cleartext stays refused by
     * network_security_config.xml for every host, so tests must use TLS too. Never called from main code.
     */
    @VisibleForTesting
    fun overrideForTest(
        baseUrl: String,
        sslSocketFactory: SSLSocketFactory,
        trustManager: X509TrustManager,
    ) {
        endpoint = Endpoint(baseUrl, newClient { it.sslSocketFactory(sslSocketFactory, trustManager) })
    }

    /** Test-only: drops any [overrideForTest] endpoint and the auth supplier. */
    @VisibleForTesting
    fun resetForTest() {
        endpoint = null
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
