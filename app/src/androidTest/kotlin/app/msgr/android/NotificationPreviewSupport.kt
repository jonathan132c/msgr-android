package app.msgr.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.net.MsgrHttp
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.LinkPreview
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.rules.ExternalResource
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A TLS MockWebServer standing in for the relay's mailbox (MSGR-3.11-ANDROID): GET /v1/messages serves every queued
 * envelope (ciphertext only) and DELETE /v1/messages/{guid} acknowledges one. Everything else is a 404. [served]
 * records every response body the relay sent, and [received] every request the app sent it — two independent
 * records, so a test can prove no plaintext crossed the relay in either direction. [served] alone cannot: it holds
 * only bodies this server built from its own queued ciphertext (MSGR-11.39-ANDROID).
 *
 * [routes] answers anything the mailbox routes do not (MSGR-5.12-ANDROID's round trip adds the peer's key bundle, its
 * PUT /v1/messages and the attachment store); null falls through to the 404. Every request is recorded either way.
 */
class MailboxServer(
    private val routes: (RecordedRequest) -> MockResponse? = { null },
) : ExternalResource() {
    private val server = MockWebServer()
    private val pending = ConcurrentLinkedQueue<Pair<String, String>>()

    /** Every body the relay served, in order. */
    val served = CopyOnWriteArrayList<String>()

    /**
     * Every request the relay received, in order, 404s included: "METHOD path", then each header, then the body —
     * everything the app put on the wire to it.
     */
    val received = CopyOnWriteArrayList<String>()

    /**
     * When (SystemClock.elapsedRealtime) the relay first served each envelope guid on a GET /v1/messages — the
     * moment the message arrived on the device (MSGR-19.1-ANDROID's AC1 bound is measured from it).
     */
    val servedAt = ConcurrentHashMap<String, Long>()

    /** Waits, bounded, until a request matching [predicate] has been received (never a fixed sleep); true if so. */
    fun awaitReceived(predicate: (String) -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + ASYNC_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (received.any(predicate)) return true
            Thread.sleep(REQUEST_POLL_MS)
        }
        return received.any(predicate)
    }

    /** An https url on this server (the TLS certificate MsgrHttp trusts), e.g. a presigned object-store url. */
    fun url(path: String): String = server.url(path).toString()

    /** Queues one delivered envelope (guid, JSON item) for the next GET /v1/messages. */
    fun enqueue(
        guid: String,
        json: String,
    ) {
        pending += guid to json
    }

    override fun before() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    // Recorded before routing, so traffic the relay has no route for is checked too. The body is a
                    // one-shot buffer: read a copy here, the only place it is still available.
                    received += "${request.method} $path\n${request.headers}\n${request.body.clone().readUtf8()}"
                    return when {
                        request.method == "GET" && path == "/v1/messages" -> {
                            val batch = pending.toList()
                            val now = SystemClock.elapsedRealtime()
                            batch.forEach { servedAt.putIfAbsent(it.first, now) }
                            val body = """{"messages":[${batch.joinToString(",") { it.second }}],"more":false}"""
                            served += body
                            MockResponse().setBody(body)
                        }
                        request.method == "DELETE" && path.startsWith("/v1/messages/") -> {
                            val guid = path.removePrefix("/v1/messages/")
                            pending.removeAll { it.first == guid }
                            MockResponse().setResponseCode(204)
                        }
                        else -> routes(request) ?: MockResponse().setResponseCode(404).setBody("{}")
                    }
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
 * A fresh install of a peer that writes to THIS device (the seeded account, device 1) over a real libsignal session:
 * its first message is a PQXDH pre-key message built from a bundle whose private keys live in msgr.db, so the app
 * decrypts it on device exactly as it would a relayed one. MSGR-19.4-ANDROID: [sibling] builds instead another device of
 * THIS account (the seeded aci and identity key, device [deviceId]), whose envelopes the app reads as its own.
 */
class Peer private constructor(
    /** The peer's account id; one conversation per peer, so one notification per peer. */
    val aci: String,
    private val identity: IdentityKeyPair,
    private val deviceId: Int,
) {
    constructor() : this(UUID.randomUUID().toString(), IdentityKeyPair.generate(), 1)

    private val store = TofuInMemorySignalProtocolStore(identity, PEER_REGISTRATION_ID)
    private val device = SignalProtocolAddress(SERVED_ACI, 1)

    /**
     * The GET /v1/keys/{aci}/{device} reply (relay wire shape) for this peer's device 1, MSGR-5.12-ANDROID: a fresh
     * signed, one-time and Kyber pre-key whose private halves stay in this peer's store, so the app's real
     * MessageSender builds its PQXDH session from it and [open] decrypts what the app sends.
     */
    @Synchronized
    fun keysJson(): String {
        val id = nextKeyId.incrementAndGet()
        val now = System.currentTimeMillis()
        val preKey = ECKeyPair.generate()
        val signed = ECKeyPair.generate()
        val signedSignature = identity.privateKey.calculateSignature(signed.publicKey.serialize())
        val kyber = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSignature = identity.privateKey.calculateSignature(kyber.publicKey.serialize())
        store.storePreKey(id, PreKeyRecord(id, preKey))
        store.storeSignedPreKey(id, SignedPreKeyRecord(id, now, signed, signedSignature))
        store.storeKyberPreKey(id, KyberPreKeyRecord(id, now, kyber, kyberSignature))
        val b64 = Base64.getEncoder()
        // The wire carries a Kyber key RAW, without libsignal's one-byte type prefix (kyberPublicKeyFromWire).
        val rawKyber = kyber.publicKey.serialize().let { it.copyOfRange(1, it.size) }
        return """{"identityKey":"${b64.encodeToString(identity.publicKey.serialize())}","devices":[""" +
            """{"deviceId":1,"registrationId":$PEER_REGISTRATION_ID,""" +
            """"signedPreKey":{"keyId":$id,"publicKey":"${b64.encodeToString(signed.publicKey.serialize())}",""" +
            """"signature":"${b64.encodeToString(signedSignature)}"},""" +
            """"preKey":{"keyId":$id,"publicKey":"${b64.encodeToString(preKey.publicKey.serialize())}"},""" +
            """"pqPreKey":{"keyId":$id,"publicKey":"${b64.encodeToString(rawKyber)}",""" +
            """"signature":"${b64.encodeToString(kyberSignature)}"}}]}"""
    }

    /**
     * Every content document in one PUT /v1/messages/{aci} body the app sent this peer, decrypted in order with this
     * peer's own session — what the peer's device would read (MSGR-5.12-ANDROID). Each body is opened once.
     */
    @Synchronized
    fun open(putBody: String): List<Content> {
        val messages = JSONObject(putBody).getJSONArray("messages")
        return (0 until messages.length()).map { index ->
            val envelope = messages.getJSONObject(index)
            val bytes = Base64.getDecoder().decode(envelope.getString("content"))
            val cipher = SessionCipher(store, device)
            // Mirrors MessageReceiver: a typed call, typing, or story envelope can start or continue the session.
            val plaintext =
                when (envelope.getString("type")) {
                    EnvelopeType.PREKEY -> cipher.decrypt(PreKeySignalMessage(bytes))
                    EnvelopeType.CALL, EnvelopeType.TYPING, EnvelopeType.STORY ->
                        preKeyMessageOrNull(bytes)?.let(cipher::decrypt) ?: cipher.decrypt(SignalMessage(bytes))
                    else -> cipher.decrypt(SignalMessage(bytes))
                }
            ContentCodec.decode(plaintext)
        }
    }

    /** The PreKeySignalMessage [bytes] parse as, or null when they are a SignalMessage (as MessageReceiver decides). */
    private fun preKeyMessageOrNull(bytes: ByteArray): PreKeySignalMessage? = try {
        PreKeySignalMessage(bytes)
    } catch (_: InvalidMessageException) {
        null
    } catch (_: InvalidVersionException) {
        null
    } catch (_: LegacyMessageException) {
        null
    } catch (_: InvalidKeyException) {
        null
    }

    /**
     * The delivered-envelope JSON (relay wire shape) of [body] — with [preview] as its link preview, MSGR-5.12-ANDROID
     * — encrypted to this device; returns guid to JSON.
     */
    @Synchronized
    fun envelope(
        body: String,
        preview: LinkPreview? = null,
    ): Pair<String, String> = envelopeOf(Content.Text(System.currentTimeMillis(), body, linkPreview = preview))

    /**
     * The delivered-envelope JSON of any content [document] (MSGR-19.1-ANDROID: a groupKey or senderKeyDistribution
     * as well as a text) encrypted 1:1 to this device as a PQXDH pre-key message; returns guid to JSON. [type] is the
     * envelope's tag: MSGR-3.21-ANDROID sends a typing document as the sender does, `typing` in pre-key form.
     */
    @Synchronized
    fun envelopeOf(
        document: Content,
        type: String = EnvelopeType.PREKEY,
    ): Pair<String, String> {
        SessionBuilder(store, device).process(deviceBundle())
        val now = System.currentTimeMillis()
        val ciphertext = SessionCipher(store, device).encrypt(ContentCodec.encode(document))
        check(ciphertext.type == CiphertextMessage.PREKEY_TYPE) { "first message type ${ciphertext.type}" }
        val content = Base64.getEncoder().encodeToString(ciphertext.serialize())
        return delivered(type, now, content, groupId = null)
    }

    /**
     * MSGR-3.22-ANDROID: the delivered-envelope JSON of a RAW document [json] — the bytes another client wrote, which
     * this build may not be able to read — padded and encrypted 1:1 to this device as a PQXDH pre-key message, tagged
     * [type]; returns guid to JSON.
     */
    @Synchronized
    fun envelopeOfDocument(
        json: String,
        type: String = EnvelopeType.PREKEY,
    ): Pair<String, String> {
        SessionBuilder(store, device).process(deviceBundle())
        val now = System.currentTimeMillis()
        val ciphertext = SessionCipher(store, device).encrypt(ContentCodec.pad(json.toByteArray()))
        check(ciphertext.type == CiphertextMessage.PREKEY_TYPE) { "first message type ${ciphertext.type}" }
        val content = Base64.getEncoder().encodeToString(ciphertext.serialize())
        return delivered(type, now, content, groupId = null)
    }

    /**
     * This peer's libsignal SenderKeyDistributionMessage for [distributionId] (MSGR-19.1-ANDROID), as GroupSender
     * creates one: its own sender key, which the app adopts from the senderKeyDistribution document it is sent in.
     */
    @Synchronized
    fun senderKeyDistribution(distributionId: UUID): ByteArray = GroupSessionBuilder(store)
        .create(self, distributionId)
        .serialize()

    /**
     * The delivered-envelope JSON of [document] encrypted ONCE under this peer's sender key for [distributionId] and
     * tagged with [groupId], as the relay fans out a PUT /groups/{id}/messages item (MSGR-19.1-ANDROID): the app
     * decrypts it with GroupCipher in GroupReceiver. Returns guid to JSON.
     */
    @Synchronized
    fun groupEnvelope(
        groupId: String,
        distributionId: UUID,
        document: Content,
    ): Pair<String, String> {
        val now = System.currentTimeMillis()
        val ciphertext = GroupCipher(store, self).encrypt(distributionId, ContentCodec.encode(document))
        val content = Base64.getEncoder().encodeToString(ciphertext.serialize())
        return delivered(EnvelopeType.CIPHERTEXT, now, content, groupId)
    }

    private fun delivered(
        type: String,
        timestamp: Long,
        content: String,
        groupId: String?,
    ): Pair<String, String> {
        val guid = UUID.randomUUID().toString()
        val group = groupId?.let { ""","groupId":"$it"""" }.orEmpty()
        val json =
            """{"guid":"$guid","type":"$type","sourceAci":"$aci","sourceDeviceId":$deviceId,""" +
                """"timestamp":$timestamp,"content":"$content"$group}"""
        return guid to json
    }

    /** This peer's own device address: the name its sender key is held under on both sides. */
    private val self: SignalProtocolAddress get() = SignalProtocolAddress(aci, deviceId)

    companion object {
        private const val PEER_REGISTRATION_ID = 3030

        /** Device [deviceId] of THIS account: the seeded aci and its identity key, as a linked device holds them. */
        fun sibling(deviceId: Int = 2): Peer = Peer(SERVED_ACI, seededIdentity, deviceId)
    }
}

private val nextKeyId = AtomicInteger(BUNDLE_KEY_ID_BASE)

/** One pre-key bundle of this device: its private halves stored in msgr.db's protocol store (on its dispatcher). */
private fun deviceBundle(): PreKeyBundle = runBlocking {
    val id = nextKeyId.incrementAndGet()
    val identity = seededIdentity
    val preKey = PreKeyRecord(id, ECKeyPair.generate())
    val signed = ECKeyPair.generate()
    val signedSignature = identity.privateKey.calculateSignature(signed.publicKey.serialize())
    val kyber = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
    val kyberSignature = identity.privateKey.calculateSignature(kyber.publicKey.serialize())
    msgrDb().withStore { store ->
        store.storePreKey(id, preKey)
        store.storeSignedPreKey(id, SignedPreKeyRecord(id, System.currentTimeMillis(), signed, signedSignature))
        store.storeKyberPreKey(id, KyberPreKeyRecord(id, System.currentTimeMillis(), kyber, kyberSignature))
    }
    PreKeyBundle(
        SEEDED_REGISTRATION_ID,
        1,
        id,
        preKey.keyPair.publicKey,
        id,
        signed.publicKey,
        signedSignature,
        identity.publicKey,
        id,
        kyber.publicKey,
        kyberSignature,
    )
}

/** The process-wide msgr.db, opened on its single-writer dispatcher like production. */
suspend fun msgrDb(): MsgrDb = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) }

/**
 * The posted notification tagged [tag] (one per conversation) once it satisfies [until], waiting on the shade itself —
 * bounded, never a sleep. The failure names what the shade last showed.
 */
fun awaitNotification(
    context: Context,
    tag: String,
    until: (Notification) -> Boolean = { true },
): StatusBarNotification {
    val manager = context.getSystemService(NotificationManager::class.java)
    val deadline = System.currentTimeMillis() + ASYNC_TIMEOUT_MS
    var last: StatusBarNotification? = null
    while (System.currentTimeMillis() < deadline) {
        last = manager.activeNotifications.firstOrNull { it.tag == tag }
        last?.takeIf { until(it.notification) }?.let { return it }
        Thread.sleep(NOTIFICATION_POLL_MS)
    }
    error("no matching notification for conversation within $ASYNC_TIMEOUT_MS ms; last: ${last?.notification?.allText()}")
}

/**
 * Serves one ciphertext envelope from a new peer and drains as an FCM wake does; the posted notification and the
 * (id, title) of the conversation the decrypted message created.
 */
fun MailboxServer.deliver(
    context: Context,
    body: String,
): Pair<StatusBarNotification, Pair<String, String?>> {
    val peer = Peer()
    val (guid, json) = peer.envelope(body)
    enqueue(guid, json)
    val result = runBlocking { LiveDelivery.drain(context, System.currentTimeMillis() + WAKE_BUDGET_MS) }
    assertNotNull("the drain did not run (no runtime?)", result)
    val conversation = conversationOf(peer)
    return awaitNotification(context, conversation.first) to conversation
}

/** The id and title of [peer]'s conversation, which the decrypted message created. */
fun conversationOf(peer: Peer): Pair<String, String?> = runBlocking {
    val db = msgrDb()
    val row = withContext(MsgrDb.dispatcher) { db.messages.findDirectConversation(peer.aci) }
    checkNotNull(row) { "the message was not decrypted and stored" }.id to row.title
}

/** Only "New message" under the generic title, the body in no field, and a generic lock-screen version. */
fun assertGenericEverywhere(
    notification: Notification,
    body: String,
) {
    val context = targetContext()
    val genericTitle = context.getString(R.string.notification_generic_title)
    val newMessage = context.getString(R.string.notification_new_message)
    assertEquals("title", genericTitle, notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
    assertEquals("text", newMessage, notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    assertFalse("body in a private/expanded field", notification.allText().any { body in it })
    assertGenericPublicVersion(notification, body)
}

/** The notification is VISIBILITY_PRIVATE and its lock-screen (public) version is generic. */
fun assertGenericPublicVersion(
    notification: Notification,
    body: String,
) {
    val context = targetContext()
    val genericTitle = context.getString(R.string.notification_generic_title)
    val newMessage = context.getString(R.string.notification_new_message)
    assertEquals("visibility", Notification.VISIBILITY_PRIVATE, notification.visibility)
    val lockScreen = checkNotNull(notification.publicVersion) { "no public version" }
    val extras = lockScreen.extras
    assertEquals("public title", genericTitle, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
    assertEquals("public text", newMessage, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    assertFalse("body in the public version", lockScreen.allText().any { body in it })
}

/**
 * Every piece of text a notification carries — each CharSequence extra (title, text, big text, ...), the ticker, and
 * the same for its public (lock-screen) version — so "the body appears nowhere" is checked field by field.
 */
// Bundle.get is deprecated in API 33 for typed getters, but here every key is walked whatever its type.
@Suppress("DEPRECATION")
fun Notification.allText(): List<String> {
    val texts = mutableListOf<String>()
    tickerText?.let { texts += it.toString() }
    extras?.let { bundle ->
        bundle.keySet().forEach { key ->
            when (val value = bundle.get(key)) {
                is CharSequence -> texts += value.toString()
                is Array<*> -> value.filterIsInstance<CharSequence>().forEach { texts += it.toString() }
                else -> Unit
            }
        }
    }
    publicVersion?.let { texts += it.allText() }
    return texts
}

private const val BUNDLE_KEY_ID_BASE = 90_000
private const val SEEDED_REGISTRATION_ID = 4242
private const val NOTIFICATION_POLL_MS = 50L
private const val REQUEST_POLL_MS = 20L

/** MsgrMessagingService's budget for one wake's drain. */
private const val WAKE_BUDGET_MS = 9_000L
