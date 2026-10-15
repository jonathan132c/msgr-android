package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.keys.kyberPublicKeyFromWire
import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.UntrustedIdentityException
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.io.IOException
import java.util.Base64

/** Sends one content document to a peer; [MessageSender] is the real one, tests and the outbox take the seam. */
fun interface ContentSender {
    /** Encrypts and posts [content] to every device of [peerAci] under the PUT timestamp [timestamp]. */
    fun send(
        peerAci: String,
        content: Content,
        timestamp: Long,
    ): SendResult
}

/** Outcome of [ContentSender.send]: a value, never an exception, carrying no content. */
sealed interface SendResult {
    /** Every current device of the peer got its ciphertext (the server answered 2xx). */
    data object Sent : SendResult

    /**
     * The peer is blocked (MSGR-5.6-ANDROID): refused before encrypting or any HTTP call. Not a [SendFailure] — the
     * outbox does not retry it; the message fails at once.
     */
    data object Blocked : SendResult
}

/** Why a send did not go through; the outbox retries every one of them. */
sealed interface SendFailure : SendResult {
    /** No HTTP response arrived (offline, DNS, TLS). */
    data object NetworkUnavailable : SendFailure

    /** The server refused with [status] — including a second 409/410 after the one retry. */
    data class Rejected(
        val status: Int,
    ) : SendFailure

    /** libsignal refused the peer's identity key (it changed and was not confirmed). */
    data object UntrustedIdentity : SendFailure

    /** A bundle or error body outside the wire contract, or a key libsignal rejected. */
    data object InvalidResponse : SendFailure
}

/**
 * Encrypts a content document once per device of the peer and posts the batch (MSGR-3.6-ANDROID):
 *
 * - The peer's devices are those this store holds a usable session with; with none, GET /keys/{aci}/(every device) and
 *   SessionBuilder.process each served bundle (PQXDH: signed pre-key, one-time pre-key when served, Kyber pre-key).
 * - Each device gets SessionCipher.encrypt of the padded document ([ContentCodec]); the envelope type is
 *   [EnvelopeType.PREKEY] for a PreKeySignalMessage and [EnvelopeType.CIPHERTEXT] for a SignalMessage — except a
 *   [Content.Call], which is always [EnvelopeType.CALL] (MSGR-8.2-ANDROID).
 * - PUT /messages/{aci} {timestamp, messages}. A 409 fetches bundles for missingDevices and archives the sessions of
 *   extraDevices; a 410 archives the sessions of staleDevices and fetches theirs again. Either is retried ONCE; a
 *   second failure of any kind is a [SendFailure].
 *
 * A peer the user blocked (MSGR-5.6-ANDROID) gets nothing: [SendResult.Blocked] before any encrypt or request.
 *
 * All cryptography is libsignal's. Blocking and NOT thread-safe — callers serialize every use of [store] (:app holds
 * one protocol mutex). Logs event names only, never content.
 */
// detekt ReturnCount: send/attempt/fetchBundles are guard-clause sequences; each early return is one typed failure.
@Suppress("ReturnCount")
class MessageSender(
    private val store: SignalProtocolStore,
    private val http: HttpTransport,
    private val logger: Logger? = null,
    /** True when the user blocked [peerAci] (MSGR-5.6-ANDROID): nothing is encrypted or posted to a blocked peer. */
    private val isBlocked: (peerAci: String) -> Boolean = { false },
) : ContentSender {
    override fun send(
        peerAci: String,
        content: Content,
        timestamp: Long,
    ): SendResult {
        if (isBlocked(peerAci)) {
            logger?.warn(TAG, "send_refused_blocked")
            return SendResult.Blocked
        }
        val plaintext = ContentCodec.encode(content)
        if (devices(peerAci).isEmpty()) fetchBundles(peerAci, ALL_DEVICES)?.let { return fail(it) }
        var result: SendResult = SendFailure.InvalidResponse
        for (attempt in 0..MAX_RETRIES) {
            val outcome = attempt(peerAci, plaintext, timestamp, content is Content.Call)
            result = outcome.result
            if (outcome.retry == null || attempt == MAX_RETRIES) break
            outcome.retry.invoke()?.let { return fail(it) }
        }
        return if (result == SendResult.Sent) result.also { logger?.info(TAG, "send_ok") } else fail(result)
    }

    /**
     * One encrypt + PUT; [Attempt.retry] repairs the device list before the next one, when one is allowed. [call] tags
     * every envelope [EnvelopeType.CALL] (MSGR-8.2-ANDROID).
     */
    private fun attempt(
        peerAci: String,
        plaintext: ByteArray,
        timestamp: Long,
        call: Boolean,
    ): Attempt {
        val envelopes =
            try {
                devices(peerAci).map { encrypt(SignalProtocolAddress(peerAci, it), plaintext, call) }
            } catch (_: UntrustedIdentityException) {
                return Attempt(SendFailure.UntrustedIdentity)
            } catch (_: NoSessionException) {
                return Attempt(SendFailure.InvalidResponse)
            }
        if (envelopes.isEmpty()) return Attempt(SendFailure.InvalidResponse)
        val body = MessagingJson.encodeToString(SubmitMessagesRequest(timestamp, envelopes))
        val response =
            execute(HttpRequest(HttpMethod.PUT, "/messages/$peerAci", body, authenticated = true))
                ?: return Attempt(SendFailure.NetworkUnavailable)
        return when (response.status) {
            in HTTP_OK until HTTP_MULTIPLE_CHOICES -> Attempt(SendResult.Sent)
            HTTP_CONFLICT -> {
                logger?.warn(TAG, "send_device_mismatch")
                val mismatch = parse<MismatchedDevicesResponse>(response) ?: return Attempt(SendFailure.InvalidResponse)
                Attempt(SendFailure.Rejected(response.status)) {
                    mismatch.extraDevices.forEach { archive(SignalProtocolAddress(peerAci, it)) }
                    mismatch.missingDevices.firstNotNullOfOrNull { fetchBundles(peerAci, it.toString()) }
                }
            }
            HTTP_GONE -> {
                logger?.warn(TAG, "send_stale_devices")
                val stale = parse<StaleDevicesResponse>(response) ?: return Attempt(SendFailure.InvalidResponse)
                Attempt(SendFailure.Rejected(response.status)) {
                    stale.staleDevices.forEach { archive(SignalProtocolAddress(peerAci, it)) }
                    stale.staleDevices.firstNotNullOfOrNull { fetchBundles(peerAci, it.toString()) }
                }
            }
            else -> Attempt(SendFailure.Rejected(response.status))
        }
    }

    /** The peer's devices with a session that can encrypt: device 1 plus every sub-device, archived ones excluded. */
    private fun devices(peerAci: String): List<Int> = (listOf(PRIMARY_DEVICE_ID) + store.getSubDeviceSessions(peerAci))
        .distinct()
        .sorted()
        .filter { store.loadSession(SignalProtocolAddress(peerAci, it))?.hasSenderChain() == true }

    private fun encrypt(
        address: SignalProtocolAddress,
        plaintext: ByteArray,
        call: Boolean,
    ): OutgoingEnvelope {
        val cipher = SessionCipher(store, address)
        val message = cipher.encrypt(plaintext)
        val type =
            when {
                // MSGR-8.2-ANDROID: call signaling is tagged `call` whatever libsignal's message type (the server's
                // push decisions read the tag); the receiver tells a PreKeySignalMessage from a SignalMessage itself.
                call -> EnvelopeType.CALL
                message.type == CiphertextMessage.PREKEY_TYPE -> EnvelopeType.PREKEY
                else -> EnvelopeType.CIPHERTEXT
            }
        return OutgoingEnvelope(address.deviceId, cipher.remoteRegistrationId, type, b64(message.serialize()))
    }

    /** Ends [address]'s current session (libsignal keeps it to decrypt in-flight messages); a no-op without one. */
    private fun archive(address: SignalProtocolAddress) {
        val record = store.loadSession(address) ?: return
        record.archiveCurrentState()
        store.storeSession(address, record)
    }

    /**
     * GET /keys/{aci}/{[device]} and a new session from every served bundle. Returns null on success, else why not.
     */
    private fun fetchBundles(
        peerAci: String,
        device: String,
    ): SendFailure? {
        val response =
            execute(HttpRequest(HttpMethod.GET, "/keys/$peerAci/$device", jsonBody = null, authenticated = true))
                ?: return SendFailure.NetworkUnavailable
        if (response.status !in HTTP_OK until HTTP_MULTIPLE_CHOICES) return SendFailure.Rejected(response.status)
        val bundles = parse<KeyBundleResponse>(response) ?: return SendFailure.InvalidResponse
        return try {
            val identity = IdentityKey(unb64(bundles.identityKey))
            bundles.devices.forEach { served ->
                SessionBuilder(store, SignalProtocolAddress(peerAci, served.deviceId)).process(bundle(identity, served))
            }
            null
        } catch (_: UntrustedIdentityException) {
            SendFailure.UntrustedIdentity
        } catch (_: InvalidKeyException) {
            SendFailure.InvalidResponse
        } catch (_: IllegalArgumentException) {
            // Not base64, or a Kyber key of the wrong length (kyberPublicKeyFromWire).
            SendFailure.InvalidResponse
        }
    }

    private fun bundle(
        identity: IdentityKey,
        device: DeviceBundle,
    ): PreKeyBundle {
        val oneTime = device.preKey
        return PreKeyBundle(
            device.registrationId,
            device.deviceId,
            oneTime?.keyId ?: PreKeyBundle.NULL_PRE_KEY_ID,
            oneTime?.let { ECPublicKey(unb64(it.publicKey)) },
            device.signedPreKey.keyId,
            ECPublicKey(unb64(device.signedPreKey.publicKey)),
            unb64(device.signedPreKey.signature),
            identity,
            device.pqPreKey.keyId,
            KEMPublicKey(kyberPublicKeyFromWire(unb64(device.pqPreKey.publicKey))),
            unb64(device.pqPreKey.signature),
        )
    }

    private fun execute(request: HttpRequest): HttpResponse? = try {
        http.execute(request)
    } catch (_: IOException) {
        null
    }

    private inline fun <reified T> parse(response: HttpResponse): T? = try {
        MessagingJson.decodeFromString<T>(response.body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun fail(result: SendResult): SendResult = result.also { logger?.warn(TAG, "send_failed") }

    /** One PUT's outcome; [retry] (non-null only for a 409/410) repairs sessions and returns why it could not. */
    private class Attempt(
        val result: SendResult,
        val retry: (() -> SendFailure?)? = null,
    )

    private companion object {
        const val TAG = "msgr.send"
        const val ALL_DEVICES = "*"
        const val PRIMARY_DEVICE_ID = 1

        /** A 409 or 410 is retried exactly once. */
        const val MAX_RETRIES = 1
        const val HTTP_OK = 200
        const val HTTP_MULTIPLE_CHOICES = 300
        const val HTTP_CONFLICT = 409
        const val HTTP_GONE = 410

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
    }
}
