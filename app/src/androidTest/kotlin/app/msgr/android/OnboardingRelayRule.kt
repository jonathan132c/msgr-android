package app.msgr.android

import app.msgr.android.net.MsgrHttp
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.rules.ExternalResource
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The stubbed username API for MSGR-3.17-ANDROID's onboarding tests: a TLS MockWebServer only MsgrHttp's test seam
 * trusts, answering PUT /accounts/username/reserve by the nickname in the body — 409 (no discriminator free) for one
 * in [taken], else 200 with `<nickname>.42` and a token — so ONE test can stub availability both ways. Confirm and
 * PUT /profile answer 200; everything else 404. Every request is recorded, so a test can also prove what was NOT sent.
 */
class OnboardingRelayRule(
    private val taken: Set<String> = setOf(TAKEN_NICKNAME),
) : ExternalResource() {
    val server = MockWebServer()
    val recorded = CopyOnWriteArrayList<RecordedRequest>()

    override fun before() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    recorded += request
                    return respond(request)
                }
            }
        server.start()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MsgrHttp.overrideForTest(server.url("/v1").toString().trimEnd('/'), clientTls.sslSocketFactory(), clientTls.trustManager)
    }

    override fun after() {
        MsgrHttp.resetForTest()
        server.shutdown()
    }

    private fun respond(request: RecordedRequest): MockResponse {
        val route = "${request.method} ${request.path.orEmpty().removePrefix("/v1")}"
        return when (route) {
            "PUT /accounts/username/reserve" -> {
                val nickname = JSONObject(request.body.clone().readUtf8()).getString("nickname")
                if (nickname in taken) {
                    MockResponse().setResponseCode(409).setBody("{}")
                } else {
                    json("""{"username":"$nickname.42","reservationToken":"token-$nickname"}""")
                }
            }
            "PUT /accounts/username/confirm", "PUT /profile" -> json("{}")
            else -> MockResponse().setResponseCode(404).setBody("{}")
        }
    }

    /** The recorded requests whose path (without /v1) starts with [prefix] and whose method is [method]. */
    fun requests(
        method: String,
        prefix: String,
    ): List<RecordedRequest> = recorded.filter { it.method == method && it.path.orEmpty().removePrefix("/v1").startsWith(prefix) }

    /** Recorded username, profile and discovery requests, as "METHOD path" lines, for assertions and diagnostics. */
    fun onboardingTraffic(): List<String> = recorded
        .map { "${it.method} ${it.path.orEmpty().removePrefix("/v1")}" }
        .filter { line -> ONBOARDING_PREFIXES.any { line.substringAfter(' ').startsWith(it) } }

    companion object {
        /** The nickname the stub reports unavailable (409). */
        const val TAKEN_NICKNAME = "taken"

        private val ONBOARDING_PREFIXES = listOf("/accounts/username", "/profile", "/discovery")

        private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }
}
