package app.msgr.android

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import app.msgr.android.db.MsgrDb
import app.msgr.android.net.MsgrHttp
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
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
import org.junit.rules.ExternalResource
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A TLS MockWebServer standing in for the relay's mailbox (MSGR-3.11-ANDROID): GET /v1/messages serves every queued
 * envelope (ciphertext only) and DELETE /v1/messages/{guid} acknowledges one. [served] records every response body the
 * relay sent, so a test can prove no plaintext ever crossed it. Everything else is a 404.
 */
class MailboxServer : ExternalResource() {
    private val server = MockWebServer()
    private val pending = ConcurrentLinkedQueue<Pair<String, String>>()

    /** Every body the relay served, in order. */
    val served = CopyOnWriteArrayList<String>()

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
                    return when {
                        request.method == "GET" && path == "/v1/messages" -> {
                            val body = """{"messages":[${pending.joinToString(",") { it.second }}],"more":false}"""
                            served += body
                            MockResponse().setBody(body)
                        }
                        request.method == "DELETE" && path.startsWith("/v1/messages/") -> {
                            val guid = path.removePrefix("/v1/messages/")
                            pending.removeAll { it.first == guid }
                            MockResponse().setResponseCode(204)
                        }
                        else -> MockResponse().setResponseCode(404).setBody("{}")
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
 * decrypts it on device exactly as it would a relayed one.
 */
class Peer {
    /** The peer's account id; one conversation per peer, so one notification per peer. */
    val aci: String = UUID.randomUUID().toString()
    private val store = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), PEER_REGISTRATION_ID)
    private val device = SignalProtocolAddress(SERVED_ACI, 1)

    /** The delivered-envelope JSON (relay wire shape) of [body], encrypted to this device; returns guid to JSON. */
    fun envelope(body: String): Pair<String, String> {
        SessionBuilder(store, device).process(deviceBundle())
        val now = System.currentTimeMillis()
        val ciphertext = SessionCipher(store, device).encrypt(ContentCodec.encode(Content.Text(now, body)))
        check(ciphertext.type == CiphertextMessage.PREKEY_TYPE) { "first message type ${ciphertext.type}" }
        val guid = UUID.randomUUID().toString()
        val content = Base64.getEncoder().encodeToString(ciphertext.serialize())
        val json =
            """{"guid":"$guid","type":"${EnvelopeType.PREKEY}","sourceAci":"$aci","sourceDeviceId":1,""" +
                """"timestamp":$now,"content":"$content"}"""
        return guid to json
    }

    private companion object {
        const val PEER_REGISTRATION_ID = 3030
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

/** The posted notification tagged [tag] (one per conversation), waiting on the shade itself — bounded, never a sleep. */
fun awaitNotification(
    context: Context,
    tag: String,
): StatusBarNotification {
    val manager = context.getSystemService(NotificationManager::class.java)
    val deadline = System.currentTimeMillis() + ASYNC_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
        manager.activeNotifications.firstOrNull { it.tag == tag }?.let { return it }
        Thread.sleep(NOTIFICATION_POLL_MS)
    }
    error("no notification for conversation within $ASYNC_TIMEOUT_MS ms")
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
