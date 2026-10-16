package app.msgr.android

import app.msgr.android.net.MsgrHttp
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.rules.ExternalResource
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A TLS MockWebServer behind MsgrHttp that plays msgr-server's linked-devices routes (MSGR-7.2-ANDROID) with STATE:
 * GET /v1/devices lists [devices], DELETE /v1/devices/{id} removes a non-primary one (204; 403 for device 1, 404 for
 * an unknown id), POST /v1/devices/link-code answers [linkCodeStatus], PUT /v1/provisioning/{address} 204. Everything
 * else is a 404. Every request is [recorded]. Cleartext stays refused, so this speaks TLS with a throwaway certificate
 * only MsgrHttp's test seam trusts, like TlsRegistrationServer.
 */
class TlsDevicesServer(
    initial: List<Int>,
) : ExternalResource() {
    private val server = MockWebServer()

    /** The account's device ids, primary first; DELETE removes from it. */
    val devices = CopyOnWriteArrayList(initial)
    val recorded = CopyOnWriteArrayList<RecordedRequest>()

    /** What POST /v1/devices/link-code answers: 200 with a code, or e.g. 409 at five devices. */
    @Volatile
    var linkCodeStatus = 200

    override fun before() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    recorded += request
                    return answer(request.method.orEmpty(), request.path.orEmpty().removePrefix("/v1"))
                }
            }
        server.start()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val base = server.url("/v1").toString().trimEnd('/')
        MsgrHttp.overrideForTest(base, clientTls.sslSocketFactory(), clientTls.trustManager)
    }

    override fun after() {
        MsgrHttp.resetForTest()
        server.shutdown()
    }

    private fun answer(
        method: String,
        path: String,
    ): MockResponse = when {
        method == "GET" && path == "/devices" -> json(200, list())
        method == "DELETE" && path.startsWith("/devices/") -> unlink(path.removePrefix("/devices/").toIntOrNull())
        method == "POST" && path == "/devices/link-code" ->
            if (linkCodeStatus == 200) json(200, """{"linkCode":"$LINK_CODE"}""") else json(linkCodeStatus, "{}")
        method == "PUT" && path.startsWith("/provisioning/") -> MockResponse().setResponseCode(204)
        else -> json(404, """{"error":{"code":"NOT_FOUND"}}""")
    }

    private fun unlink(id: Int?): MockResponse = when {
        id == 1 -> json(403, """{"error":{"code":"CANNOT_UNLINK_PRIMARY"}}""")
        id == null || !devices.remove(id) -> json(404, """{"error":{"code":"DEVICE_NOT_FOUND"}}""")
        else -> MockResponse().setResponseCode(204)
    }

    private fun list(): String = devices.joinToString(",", """{"devices":[""", "]}") { id ->
        val name = if (id == 1) "null" else "\"Tablet $id\""
        """{"deviceId":$id,"name":$name,"created":$CREATED,"lastSeen":$CREATED}"""
    }

    private fun json(
        status: Int,
        body: String,
    ): MockResponse = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        const val LINK_CODE = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val CREATED = 1_760_000_000_000L
    }
}
