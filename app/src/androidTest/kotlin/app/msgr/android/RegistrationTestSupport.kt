package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.net.MsgrHttp
import app.msgr.android.registration.DeviceKeyFactory
import app.msgr.android.registration.NewDeviceKeys
import app.msgr.android.registration.RegistrationDependencies
import app.msgr.core.registration.DefaultRegistrationClient
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.rules.ExternalResource
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.signal.libsignal.protocol.IdentityKeyPair
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Generous bound for anything that crosses a thread (network on Dispatchers.IO, Keystore work): 10 s, or the
 * `asyncTimeoutMs` instrumentation argument. The hosted nightly's 2-core emulator passes 30000 there: five
 * different tests timed out at 10 s on it in one week (never on the lane's emulator), one per night.
 */
val ASYNC_TIMEOUT_MS: Long =
    InstrumentationRegistry.getArguments().getString("asyncTimeoutMs")?.toLongOrNull() ?: 10_000L

/** A number PhoneNumberUtils accepts as valid in any default region (leading "+"). */
const val TEST_NUMBER = "+16502530000"

/** A served account id (the server's ACI is a UUID). */
const val SERVED_ACI = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"

/** A session id in the server's UUID form. */
const val SESSION_ID = "6f1c1f9e-8d1a-4c47-9a35-0d3b2c9e1a11"

/** "<METHOD> <path>" → replies, served in order; the last reply of a route repeats. Records every request. */
class ScriptedTransport(
    vararg script: Pair<String, HttpResponse>,
) : HttpTransport {
    private val replies = script.groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() }
    val requests = CopyOnWriteArrayList<HttpRequest>()

    override fun execute(request: HttpRequest): HttpResponse {
        requests += request
        val queue = replies["${request.method} ${request.path}"] ?: return HttpResponse(404, "{}")
        return synchronized(queue) { if (queue.size > 1) queue.removeAt(0) else queue.first() }
    }
}

/** The four happy-path replies, keyed for [ScriptedTransport]; nextCodeAt 0 means "resend allowed now". */
object HappyRoutes {
    const val CREATE = "POST /registration/session"
    const val CODE = "POST /registration/session/$SESSION_ID/code"
    const val VERIFY = "PUT /registration/session/$SESSION_ID/verify"
    const val REGISTER = "POST /registration"

    val create = CREATE to HttpResponse(200, """{"sessionId":"$SESSION_ID","nextCodeAt":0}""")
    val code = CODE to HttpResponse(200, """{"nextCodeAt":0}""")
    val verify = VERIFY to HttpResponse(200, """{"verified":true}""")
    val register = REGISTER to HttpResponse(200, """{"aci":"$SERVED_ACI","deviceId":1}""")
}

/** Deterministic keys: these tests exercise the UI flow, not libsignal (the E2E test uses the real factory). */
val fakeKeys =
    DeviceKeyFactory {
        NewDeviceKeys(
            identityKeyPair = ByteArray(64) { 1 },
            publicIdentityKey = ByteArray(33) { if (it == 0) 5 else 2 },
            registrationId = 4242,
            password = "fake-device-password-for-ui-tests",
        )
    }

/** Registration wiring over [transport]; [persisted] counts successful registrations. */
fun fakeRegistrationDependencies(
    transport: HttpTransport,
    persisted: MutableList<DeviceCredentials> = CopyOnWriteArrayList(),
) = RegistrationDependencies(
    client = DefaultRegistrationClient(transport),
    keys = fakeKeys,
    isRegistered = { false },
    persist = { credentials, _, _ -> persisted.add(credentials) },
)

/** The Keystore-backed store of the app under test. */
fun credentialStore(): DeviceCredentialStore = DeviceCredentialStore.get(InstrumentationRegistry.getInstrumentation().targetContext)

/** Starts each test with NO stored credential (so the app opens on the phone screen) and leaves none behind. */
class NoCredentialsRule : ExternalResource() {
    override fun before() {
        credentialStore().clear()
    }

    override fun after() {
        credentialStore().clear()
    }
}

/**
 * A genuine libsignal identity for seeded tests: the shell opens msgr.db (MSGR-3.3-ANDROID), which moves the seeded
 * identity into the protocol store, so it must be a real serialized IdentityKeyPair rather than placeholder bytes.
 */
val seededIdentity: IdentityKeyPair by lazy { IdentityKeyPair.generate() }

/**
 * Stores a credential BEFORE the activity launches, so the app opens on the chat shell. By default the seeded account
 * has also finished onboarding (MSGR-3.17-ANDROID), so suites about the shell land on it; [onboarded] = false seeds a
 * registered account that has not, which launches into onboarding unless msgr.db holds a username.
 */
class SeededCredentialsRule(
    private val onboarded: Boolean = true,
) : ExternalResource() {
    private val localRelay = TlsRegistrationServer(emptyMap())

    // Fixture accounts are not registered at the production URL. An inner test-specific TLS server can
    // override this default; otherwise the local 404 keeps background work away from real services.
    override fun apply(base: Statement, description: Description): Statement = localRelay.apply(super.apply(base, description), description)

    override fun before() {
        credentialStore().clear()
        credentialStore().save(
            DeviceCredentials(SERVED_ACI, 1, "seeded-device-password"),
            seededIdentity.serialize(),
            4242,
        )
        if (onboarded) check(credentialStore().markOnboardingComplete()) { "onboarding flag not committed" }
    }

    override fun after() {
        credentialStore().clear()
    }
}

/**
 * A MockWebServer that speaks TLS with a throwaway certificate which ONLY MsgrHttp's test seam trusts — the platform
 * refuses cleartext for every host, so the registration E2E runs over HTTPS like production. [routes] is keyed like
 * [ScriptedTransport] with paths relative to /v1.
 */
class TlsRegistrationServer(
    private val routes: Map<String, MockResponse>,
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
                    val key = "${request.method} ${request.path.orEmpty().removePrefix("/v1")}"
                    return routes[key] ?: MockResponse().setResponseCode(404).setBody("{}")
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
}

/** A node whose text matches [regex] (hasText only does substring/exact). */
fun hasTextMatching(regex: Regex): SemanticsMatcher = SemanticsMatcher("text matches $regex") { node ->
    node.config.getOrNull(SemanticsProperties.Text)?.any { regex.matches(it.text) } == true
}

/** A heading with exactly [text]. */
fun heading(text: String): SemanticsMatcher = hasText(text) and isHeading()

/** Waits (bounded) until a node matching [matcher] exists — network replies arrive off the compose clock. */
fun ComposeTestRule.awaitNode(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
}

/**
 * Scrolls the lazy list tagged [listTag] until a node matching [target] is composed, retrying (bounded) while the
 * list itself is still being replaced — after a navigation transition, or when a second flow re-emits, a list node
 * resolved a frame earlier can detach mid-scroll ("node is no longer in the tree"). Each attempt re-resolves the list.
 */
fun ComposeTestRule.scrollListToNode(
    listTag: String,
    target: SemanticsMatcher,
) {
    waitForIdle()
    awaitNode(hasTestTag(listTag))
    var lastFailure: Throwable? = null
    try {
        waitUntil(ASYNC_TIMEOUT_MS) {
            val attempt = runCatching { onNodeWithTag(listTag).performScrollToNode(target) }
            lastFailure = attempt.exceptionOrNull()
            attempt.isSuccess
        }
    } catch (timeout: ComposeTimeoutException) {
        throw AssertionError("could not scroll $listTag to ${target.description}", lastFailure ?: timeout)
    }
}

/**
 * Registration now ends on the "Restore from backup" offer (MSGR-9.2-ANDROID): waits for it and taps "Not now", the
 * path a user with no backup takes to the chat shell.
 */
fun ComposeTestRule.skipRestoreOffer() {
    awaitNode(hasText("Not now"))
    onNode(hasText("Not now")).performClick()
}

/** Matcher for a registration input field by its test tag. */
fun field(tag: String): SemanticsMatcher = hasTestTag(tag)
