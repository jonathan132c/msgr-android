package app.msgr.core.liveproof

import app.msgr.core.keys.PreKeyManager
import app.msgr.core.keys.PreKeyUploadResult
import app.msgr.core.messaging.EnvelopeProcessor
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MailboxPage
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessageSender
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessagingJson
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.TypingState
import app.msgr.core.registration.DefaultRegistrationClient
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.registration.NewDevice
import app.msgr.core.registration.RegistrationResult
import app.msgr.core.screenshots.InMemoryScreenshotPolicyStore
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import java.net.URI
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID

/** Opt-in real-relay exchange with the Swift production protocol stack; no mock relay or mock cryptography. */
class LiveCrossPlatformTest {
    @Test
    fun `encrypted exchange with iOS through live relay`() {
        val directory = System.getenv("MSGR_LIVE_DIR")
        assumeTrue(directory != null, "run the live harness with MSGR_LIVE_DIR")
        val root = Path.of(requireNotNull(directory))
        val config = Json.decodeFromString<Map<String, String>>(Files.readString(root.resolve("android-session.json")))
        val http = LiveTransport(config.getValue("baseURL"))
        val identity = IdentityKeyPair.generate()
        val registrationId = (1..16_380).random()
        val protocol = TofuInMemorySignalProtocolStore(identity, registrationId)
        val password = UUID.randomUUID().toString() + UUID.randomUUID().toString()
        val registered =
            DefaultRegistrationClient(http).register(
                config.getValue("sessionId"),
                NewDevice(identity.publicKey.serialize(), registrationId, "Android live protocol test", password),
            )
        check(registered is RegistrationResult.Success) { "Live registration failed: $registered" }
        val credential = registered.value
        http.credential = credential
        val clock = System::currentTimeMillis
        assertEquals(PreKeyUploadResult.Success, PreKeyManager(protocol, http, clock).initialUpload())
        writePrivate(root.resolve("android-ready.json"), mapOf("aci" to credential.aci, "password" to password))
        if (config["mode"] == "phone") {
            replyToPhone(root, protocol, http, credential)
            return
        }
        exchange(root, protocol, http, credential)
    }

    private fun exchange(
        root: Path,
        protocol: TofuInMemorySignalProtocolStore,
        http: LiveTransport,
        credential: DeviceCredentials,
    ) {
        val clock = System::currentTimeMillis
        val deadline = clock() + TIMEOUT_MS
        val peerFile = root.resolve("ios-ready.json")
        while (!Files.exists(peerFile) && clock() < deadline) Thread.sleep(POLL_MS)
        val peer = Json.decodeFromString<Map<String, String>>(Files.readString(peerFile)).getValue("aci")
        val messages = InMemoryMessageStore()
        val sender = MessageSender(protocol, http)
        val receiver = MessageReceiver(
            protocol,
            protocol,
            messages,
            sender,
            TypingState(clock),
            object : MessagingPrefs {},
            credential.aci,
            clock,
        )
        val processor = EnvelopeProcessor(receiver, messages, clock)
        val outbox = Outbox(messages, sender, credential.aci, clock, InMemoryScreenshotPolicyStore())
        val conversation = messages.directConversation(peer, clock())
        val sent = outbox.enqueue(conversation.id, "android-to-ios-live")
        outbox.runDue(clock() + Outbox.ATTEMPT_AT_MS.first())
        var received = false
        var delivered = false
        while (clock() < deadline && !(received && delivered)) {
            val response = http.execute(HttpRequest(HttpMethod.GET, "/messages", null, true))
            assertEquals(200, response.status)
            val page = MessagingJson.decodeFromString<MailboxPage>(response.body)
            for (wire in page.messages) {
                processor.process(wire.toIncoming())
                val before = messages.messages(conversation.id).size
                processor.process(wire.toIncoming())
                assertEquals(before, messages.messages(conversation.id).size, "redelivery created a duplicate")
                assertEquals(
                    200,
                    http.execute(HttpRequest(HttpMethod.DELETE, "/messages/${wire.guid}", null, true)).status,
                )
            }
            val rows = messages.messages(conversation.id)
            received = rows.any { it.body == "ios-to-android-live" }
            delivered = rows.any { it.id == sent.id && it.status == MessageStatus.Delivered }
            if (!(received && delivered)) Thread.sleep(POLL_MS)
        }
        assertTrue(received, "Android never decrypted the iOS message")
        assertTrue(delivered, "Android never processed iOS's encrypted delivery receipt")
        writePrivate(
            root.resolve("android-result.json"),
            mapOf("result" to "passed", "transport" to "HTTPS mailbox", "peer" to "iOS"),
        )
    }

    private fun replyToPhone(
        root: Path,
        protocol: TofuInMemorySignalProtocolStore,
        http: LiveTransport,
        credential: DeviceCredentials,
    ) {
        val clock = System::currentTimeMillis
        val messages = InMemoryMessageStore()
        val sender = MessageSender(protocol, http)
        val receiver = MessageReceiver(
            protocol,
            protocol,
            messages,
            sender,
            TypingState(clock),
            object : MessagingPrefs {},
            credential.aci,
            clock,
        )
        val processor = EnvelopeProcessor(receiver, messages, clock)
        val outbox = Outbox(messages, sender, credential.aci, clock, InMemoryScreenshotPolicyStore())
        val deadline = clock() + PHONE_TIMEOUT_MS
        var replyId: String? = null
        while (clock() < deadline) {
            val response = http.execute(HttpRequest(HttpMethod.GET, "/messages", null, true))
            assertEquals(200, response.status)
            for (wire in MessagingJson.decodeFromString<MailboxPage>(response.body).messages) {
                processor.process(wire.toIncoming())
                assertEquals(
                    200,
                    http.execute(HttpRequest(HttpMethod.DELETE, "/messages/${wire.guid}", null, true)).status,
                )
                val conversation = messages.directConversation(requireNotNull(wire.sourceAci), clock())
                val rows = messages.messages(conversation.id)
                if (replyId == null && rows.any { it.body == "iphone-device-live" }) {
                    replyId = outbox.enqueue(conversation.id, "android-to-iphone-live").id
                    outbox.runDue(clock() + Outbox.ATTEMPT_AT_MS.first())
                }
                if (replyId != null && rows.any { it.id == replyId && it.status == MessageStatus.Delivered }) {
                    writePrivate(
                        root.resolve("phone-result.json"),
                        mapOf("result" to "passed", "transport" to "physical iPhone UI and Android protocol"),
                    )
                    return
                }
            }
            Thread.sleep(POLL_MS)
        }
        error("The physical iPhone exchange did not complete")
    }

    private fun writePrivate(path: Path, value: Map<String, String>) {
        Files.writeString(path, Json.encodeToString(value))
        Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
    }

    private companion object {
        const val TIMEOUT_MS = 180_000L
        const val POLL_MS = 2_000L
        const val PHONE_TIMEOUT_MS = 600_000L
    }
}

/** Real TLS transport, with no custom trust manager and credentials only on authenticated relay requests. */
private class LiveTransport(private val base: String) : HttpTransport {
    var credential: DeviceCredentials? = null
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    init {
        require(URI(base).scheme == "https")
    }

    override fun execute(request: HttpRequest): HttpResponse {
        val builder = java.net.http.HttpRequest.newBuilder(URI("$base/v1${request.path}"))
            .timeout(Duration.ofSeconds(30))
        if (request.jsonBody != null) builder.header("Content-Type", "application/json")
        if (request.authenticated) builder.header("Authorization", requireNotNull(credential).basicAuthHeader())
        builder.method(
            request.method.name,
            request.jsonBody?.let(java.net.http.HttpRequest.BodyPublishers::ofString)
                ?: java.net.http.HttpRequest.BodyPublishers.noBody(),
        )
        val response = client.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString())
        return HttpResponse(response.statusCode(), response.body())
    }
}
