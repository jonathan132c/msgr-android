package app.msgr.android

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.device.CredentialState
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.registration.RegistrationTags
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A TLS MockWebServer for live delivery (MSGR-3.7-ANDROID): GET /v1/messages answers an empty mailbox, and every
 * /v1/websocket upgrade is handed to [upgrade] and queued in [upgrades], which tests wait on with a bound — never a
 * sleep. Everything else is a 404.
 */
class LiveDeliveryServer(
    private val upgrade: () -> MockResponse,
) : ExternalResource() {
    private val server = MockWebServer()

    /** Every /v1/websocket request, in arrival order. */
    val upgrades = LinkedBlockingQueue<RecordedRequest>()

    override fun before() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/v1/messages" -> MockResponse().setBody("""{"messages":[],"more":false}""")
                    "/v1/websocket" -> upgrade().also { upgrades += request }
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        server.start()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MsgrHttp.overrideForTest(
            server.url("/v1").toString().trimEnd('/'),
            clientTls.sslSocketFactory(),
            clientTls.trustManager,
        )
    }

    override fun after() {
        MsgrHttp.resetForTest()
        server.shutdown()
    }
}

/**
 * The WebSocket upgrade as the real app sends it (MSGR-3.7-ANDROID AC5): the device's Basic credential on a TLS
 * upgrade to /v1/websocket. OkHttp rewrites a wss:// URL to https:// in Request.url, so the wss scheme is proven by the
 * URL the client was given (MsgrHttp.webSocketUrl) plus a non-null TLS handshake on the recorded upgrade.
 */
@RunWith(AndroidJUnit4::class)
class LiveDeliveryUpgradeTest {
    private val opened = LinkedBlockingQueue<Unit>()
    private val server =
        LiveDeliveryServer {
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(
                        webSocket: WebSocket,
                        response: Response,
                    ) {
                        opened += Unit
                    }

                    // Answer the client's close frame (LiveDelivery.resetForTest closes gracefully with 1000) so the
                    // close handshake completes and MockWebServer.shutdown() can drain its queue instead of giving up.
                    override fun onClosing(
                        webSocket: WebSocket,
                        code: Int,
                        reason: String,
                    ) {
                        webSocket.close(code, reason)
                    }
                },
            )
        }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(server)

    @Before
    fun noSocket() = LiveDelivery.resetForTest()

    @After
    fun closeSocket() = LiveDelivery.resetForTest()

    @Test
    fun theUpgradeCarriesTheDevicesBasicCredentialOverTlsToTheWssUrl() {
        runBlocking { LiveDelivery.connectForTest(targetContext()) }

        val upgrade = checkNotNull(server.upgrades.poll(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS)) { "no upgrade request" }
        assertNotNull("the server side never opened", opened.poll(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        val expected = checkNotNull(credentialStore().load()) { "no seeded credential" }.basicAuthHeader()
        assertEquals("Authorization header", expected, upgrade.getHeader("Authorization"))
        assertTrue("Authorization is not Basic: ${upgrade.getHeader("Authorization")}", expected.startsWith("Basic "))
        assertEquals("path", "/v1/websocket", upgrade.path)
        assertTrue("not an upgrade: ${upgrade.getHeader("Upgrade")}", "websocket".equals(upgrade.getHeader("Upgrade"), true))
        assertNotNull("the upgrade was not TLS", upgrade.handshake)
        val url = MsgrHttp.webSocketUrl()
        assertTrue("socket URL scheme: $url", url.startsWith("wss://"))
        assertTrue("socket URL path: $url", url.endsWith("/v1/websocket"))
    }
}

/**
 * A 401 on the upgrade (MSGR-3.7-ANDROID AC5): the app leaves the chat shell for the re-register screen, the
 * credential is marked invalid, and no further connection is attempted within 10 s.
 */
@RunWith(AndroidJUnit4::class)
class LiveDeliveryUnauthorizedTest {
    private val server =
        LiveDeliveryServer {
            MockResponse().setResponseCode(401).setBody("""{"error":{"code":"UNAUTHORIZED"}}""")
        }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(server).around(compose)

    @Before
    fun noSocket() = LiveDelivery.resetForTest()

    @After
    fun reset() {
        LiveDelivery.resetForTest()
        CredentialState.clear()
    }

    @Test
    fun aRefusedUpgradeShowsTheReRegisterScreenAndNeverRetries() {
        // The app opened on the shell (a credential is stored). Its own foreground may already be connecting, and may
        // already have been refused; this makes the attempt certain (connects are serialized, and once the credential
        // is invalid a connect does nothing).
        runBlocking { LiveDelivery.connectForTest(targetContext()) }

        assertNotNull("no upgrade attempt", server.upgrades.poll(ASYNC_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        compose.awaitNode(field(RegistrationTags.PHONE_FIELD))
        assertTrue("credential not marked invalid", credentialStore().isInvalid())
        assertNull("the shell is still reachable: registered=${credentialStore().exists()}", credentialStore().load())
        // Everything queued so far preceded the invalidation (with the credential invalid nothing can connect).
        server.upgrades.clear()
        assertNull(
            "a further /v1/websocket attempt within 10 s",
            server.upgrades.poll(NO_RETRY_WINDOW_MS, TimeUnit.MILLISECONDS),
        )
    }

    private companion object {
        const val NO_RETRY_WINDOW_MS = 10_000L
    }
}
