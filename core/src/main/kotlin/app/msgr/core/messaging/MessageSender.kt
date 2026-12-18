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
 * This device's own account, for multi-device sending (MSGR-7.2-ANDROID): [ownAci], this device's [ownDeviceId], and
 * [ownDevices] — every device id of the account (this one included) as last listed by GET /devices, or null while
 * unknown. With no device but this one, nothing is synced. [listGeneration] changes with every successful GET
 * /devices (OwnDevices.generation), even one that lists the same ids: a sibling that served no keys is asked again
 * once per listing, not on every send (MSGR-11.31).
 */
class SelfSync(
    val ownAci: String,
    val ownDeviceId: Int,
    val ownDevices: () -> List<Int>?,
    val listGeneration: () -> Long = { 0L },
) {
    override fun toString(): String = "SelfSync(ownDeviceId=$ownDeviceId)"
}

/**
 * Encrypts a content document once per device of the peer and posts the batch (MSGR-3.6-ANDROID):
 *
 * - The peer's devices are those this store holds a usable session with; with none, GET /keys/{aci}/(every device) and
 *   SessionBuilder.process each served bundle (PQXDH: signed pre-key, one-time pre-key when served, Kyber pre-key).
 * - Each device gets SessionCipher.encrypt of the padded document ([ContentCodec]); the envelope type is
 *   [EnvelopeType.PREKEY] for a PreKeySignalMessage and [EnvelopeType.CIPHERTEXT] for a SignalMessage — except a
 *   [Content.Call], which is always [EnvelopeType.CALL] (MSGR-8.2-ANDROID), and a [Content.Typing], which is always
 *   [EnvelopeType.TYPING] (MSGR-3.19-ANDROID: the relay's push wake reads the tag, and wakes no one for typing).
 * - PUT /messages/{aci} {timestamp, messages}. A 409 fetches bundles for missingDevices and archives the sessions of
 *   extraDevices; a 410 archives the sessions of staleDevices and fetches theirs again. Either is retried ONCE; a
 *   second failure of any kind is a [SendFailure].
 *
 * A peer the user blocked (MSGR-5.6-ANDROID) gets nothing: [SendResult.Blocked] before any encrypt or request.
 *
 * Multi-device (MSGR-7.2-ANDROID, with [selfSync]): after a text, reaction, edit, pin or timer update reached the
 * peer, the same document is wrapped as `{"v":1,"kind":"sentSync","destinationAci","timestamp","content"}` and sent as
 * ONE more batch, PUT /messages/{ownAci}, to every own device except this one — sessions with a sibling that has none
 * are built from GET /keys/{ownAci}/{deviceId} (a sibling whose answer built no session is not asked again until the
 * device list changes, MSGR-11.31), and the batch gets the same 409/410 repair-and-retry-once. A bundle
 * served for the own aci (either path) must carry this device's own identity key — every linked device shares it — or
 * no session is built and the sync fails as [SendFailure.UntrustedIdentity]. Receipts,
 * typing and sentSyncs themselves are never synced; neither is anything when the account has no other device. A failed
 * sync is logged and does not change the peer's [SendResult]: the message did reach the peer.
 *
 * Note to Self (MSGR-3.20-ANDROID, with [selfSync]): a document to the own aci is [SendResult.Sent] with no request
 * when there is no sibling, else it is only the sentSync batch to the siblings ([sendToSelf]). A groupDisband to the
 * own aci (MSGR-33.3-ANDROID) is the one exception: the document itself, unwrapped, to every sibling.
 *
 * Account state (MSGR-18.4-ANDROID, [syncNickname]): a `nicknameSync` document goes ONLY to the own siblings,
 * unwrapped, in `sync`-tagged envelopes — whatever peer [send] is handed, it is never addressed to anyone else.
 * Group sends (MSGR-6.17-ANDROID, [establish]) build an own-device session with no request but the bundle fetch.
 *
 * All cryptography is libsignal's. Blocking and NOT thread-safe — callers serialize every use of [store] (:app holds
 * one protocol mutex). Logs event names only, never content.
 */
// detekt ReturnCount: send/attempt/fetchBundles are guard-clause sequences; each early return is one typed failure.
// TooManyFunctions: the one sender owns the whole batch protocol (peer batch, sentSync batch, repair); each private
// helper is one step of it, and splitting them out would hand two classes the same store and lock discipline.
@Suppress("ReturnCount", "TooManyFunctions")
class MessageSender(
    private val store: SignalProtocolStore,
    private val http: HttpTransport,
    private val logger: Logger? = null,
    /** True when the user blocked [peerAci] (MSGR-5.6-ANDROID): nothing is encrypted or posted to a blocked peer. */
    private val isBlocked: (peerAci: String) -> Boolean = { false },
    /** This account's other devices get a sentSync copy of each sent message (MSGR-7.2-ANDROID); null: none. */
    private val selfSync: SelfSync? = null,
) : ContentSender,
    OwnDeviceSessions {
    /**
     * Own siblings of the listing [unservedFor] (ids + [SelfSync.listGeneration]) whose GET /keys/{ownAci}/{id}
     * answered but built no session (MSGR-11.31): not fetched again on every synced send, only after the next GET
     * /devices. A fetch with no answer at all (offline) is not remembered, so it is retried on the next send.
     */
    private val unserved = mutableSetOf<Int>()
    private var unservedFor: Pair<List<Int>?, Long>? = null

    override fun send(
        peerAci: String,
        content: Content,
        timestamp: Long,
    ): SendResult {
        // MSGR-18.4-ANDROID: account state goes to this account's own devices only, whatever peer it names.
        if (content is Content.NicknameSync) return syncNickname(content)
        if (isBlocked(peerAci)) {
            logger?.warn(TAG, "send_refused_blocked")
            return SendResult.Blocked
        }
        val sync = selfSync
        if (sync != null && peerAci == sync.ownAci) return sendToSelf(sync, content, timestamp)
        val plaintext = ContentCodec.encode(content)
        if (devices(peerAci).isEmpty()) fetchBundles(peerAci, ALL_DEVICES)?.let { return fail(it) }
        val result = deliver(peerAci, plaintext, timestamp, tag = fixedTag(content))
        if (result != SendResult.Sent) return fail(result)
        logger?.info(TAG, "send_ok")
        syncToOwnDevices(peerAci, content, timestamp)
        return result
    }

    /**
     * Encrypts [plaintext] for every sessioned device of [aci] and posts it, with the one 409/410 retry. A non-null
     * [tag] is every envelope's type ([fixedTag]: call MSGR-8.2-ANDROID, typing MSGR-3.19-ANDROID); null tags each by
     * libsignal's message type. A sentSync batch is never tagged.
     */
    private fun deliver(
        aci: String,
        plaintext: ByteArray,
        timestamp: Long,
        tag: String? = null,
    ): SendResult {
        var result: SendResult = SendFailure.InvalidResponse
        for (attempt in 0..MAX_RETRIES) {
            val outcome = attempt(aci, plaintext, timestamp, tag)
            result = outcome.result
            if (outcome.retry == null || attempt == MAX_RETRIES) break
            outcome.retry.invoke()?.let { return it }
        }
        return result
    }

    /**
     * Note to Self (MSGR-3.20-ANDROID): a document addressed to this account's own aci. The stored outgoing row on
     * this device IS the message, so it is [SendResult.Sent] without any request when the account has no other
     * device — before this, the blind GET /keys/{ownAci}/(every device) built at most a session with this very device,
     * which [devices] excludes, so every attempt ended as [SendFailure.InvalidResponse] from the empty batch and the
     * row failed. With linked siblings, a synced kind reaches them as the ordinary sentSync batch naming the own aci
     * (their MessageReceiver files it under Note to Self); a failed sync is logged and does not fail the message, as
     * for any other sentSync. Receipts and typing to oneself send nothing.
     */
    private fun sendToSelf(
        sync: SelfSync,
        content: Content,
        timestamp: Long,
    ): SendResult {
        // MSGR-33.3-ANDROID: a groupDisband reaches the own siblings as the document itself (never a sentSync), each in
        // ordinary session encryption, so their receive path confirms and wipes the group as any member's does.
        if (content is Content.GroupDisband) {
            return fanOutToSiblings(sync, ContentCodec.encode(content), timestamp, tag = null, "group_disband_self")
        }
        logger?.info(TAG, "send_self_local")
        if (isSynced(content)) syncToSiblings(sync, sync.ownAci, content, timestamp)
        return SendResult.Sent
    }

    /**
     * The sentSync batch (MSGR-7.2-ANDROID): [content], just delivered to [peerAci], wrapped for every own device
     * except this one. Does nothing without [selfSync], for a kind that is not synced, or with no other own device.
     * A Note to Self send never gets here ([sendToSelf] syncs it itself), so nothing is synced twice.
     */
    private fun syncToOwnDevices(
        peerAci: String,
        content: Content,
        timestamp: Long,
    ) {
        val sync = selfSync ?: return
        if (!isSynced(content) || peerAci == sync.ownAci) return
        syncToSiblings(sync, peerAci, content, timestamp)
    }

    /** [content] for [peerAci], wrapped as a sentSync, to every own device except this one (none listed: nothing). */
    private fun syncToSiblings(
        sync: SelfSync,
        peerAci: String,
        content: Content,
        timestamp: Long,
    ) {
        val wrapped = Content.SentSync(peerAci, timestamp, ContentCodec.encodeJson(content))
        fanOutToSiblings(sync, ContentCodec.encode(wrapped), timestamp, tag = null, event = "self_sync")
    }

    /**
     * An account-state document (MSGR-18.4-ANDROID: a [Content.NicknameSync]) to this account's own other devices:
     * the document itself, NEVER wrapped in a sentSync, in ONE batch PUT /messages/{ownAci} whose every envelope is
     * tagged [EnvelopeType.SYNC], over the same sibling sessions, bundle fetches and 409/410 repair as the sentSync
     * fan-out. It names a peer but is never addressed to one: nothing here sends to [Content.NicknameSync.peerAci].
     * [SendResult.Sent] with no request when there is no [selfSync] or no sibling — the local store write is the save.
     */
    fun syncNickname(document: Content.NicknameSync): SendResult {
        val sync = selfSync ?: return SendResult.Sent
        val plaintext = ContentCodec.encode(document)
        return fanOutToSiblings(sync, plaintext, document.timestamp, EnvelopeType.SYNC, "nickname_sync")
    }

    /**
     * [plaintext] to every own device except this one (none listed: [SendResult.Sent], nothing sent), under the PUT
     * timestamp [timestamp] and envelope [tag] (null: by libsignal's message type). Logs `<event>_ok` only when every
     * listed sibling got it, else `<event>_failed`.
     */
    private fun fanOutToSiblings(
        sync: SelfSync,
        plaintext: ByteArray,
        timestamp: Long,
        tag: String?,
        event: String,
    ): SendResult {
        val listed = sync.ownDevices()
        val siblings = listed?.filter { it != sync.ownDeviceId }?.distinct().orEmpty()
        if (siblings.isEmpty()) return SendResult.Sent
        val failures = sessionSiblings(sync.ownAci, listed to sync.listGeneration(), siblings)
        val result =
            if (devices(sync.ownAci).isEmpty()) {
                failures.firstOrNull() ?: SendFailure.InvalidResponse
            } else {
                deliver(sync.ownAci, plaintext, timestamp, tag)
            }
        // A sibling skipped as unserved is still a sibling that did not get this message.
        if (result == SendResult.Sent && failures.isEmpty() && unserved.isEmpty()) {
            logger?.info(TAG, "${event}_ok")
        } else {
            logger?.warn(TAG, "${event}_failed")
        }
        return result
    }

    /**
     * Builds a session with each of [siblings] (all in [listing]) that has none, from GET /keys/{[ownAci]}/{id}, and
     * returns why the fetches that failed did. A sibling already in [unserved] for this same [listing] is skipped
     * (MSGR-11.31); every sibling still without a session afterwards is remembered there, except one whose fetch got
     * no answer at all.
     */
    private fun sessionSiblings(
        ownAci: String,
        listing: Pair<List<Int>?, Long>,
        siblings: List<Int>,
    ): List<SendFailure> {
        if (listing != unservedFor) {
            unservedFor = listing
            unserved.clear()
        }
        val sessioned = devices(ownAci).toSet()
        val unsessioned = siblings.filterNot { it in sessioned }
        val offline = mutableSetOf<Int>()
        // One sibling whose bundle cannot be fetched must not block the sync to every other sibling.
        val failures =
            unsessioned.filterNot { it in unserved }.mapNotNull { id ->
                fetchBundles(ownAci, "$id").also { if (it == SendFailure.NetworkUnavailable) offline += id }
            }
        unserved.clear()
        unserved += unsessioned.toSet() - devices(ownAci).toSet() - offline
        return failures
    }

    /**
     * MSGR-6.17-ANDROID: a session with own device [deviceId] for a group send, nothing posted; the served identity
     * must be this device's own even without [selfSync]. Leaves the sentSync bookkeeping ([unserved]) untouched.
     */
    override fun establish(
        ownAci: String,
        deviceId: Int,
    ): SendFailure? = fetchBundles(ownAci, "$deviceId", own = true)

    /**
     * The kinds a linked device must see as sent: never receipts, typing, or a sentSync (which would loop). A
     * [Content.ScreenshotPolicy] (MSGR-33.9-ANDROID) is this account's own requirement, so its siblings learn it; a
     * [Content.ScreenshotLock] is one device's state and is never synced.
     */
    private fun isSynced(content: Content): Boolean = when (content) {
        is Content.Text, is Content.Reaction, is Content.Edit, is Content.Pin, is Content.TimerUpdate,
        is Content.ScreenshotPolicy,
        -> true
        else -> false
    }

    /**
     * The envelope type every device's envelope of [content] carries whatever libsignal's message type, or null for
     * PREKEY/CIPHERTEXT by message type: call signaling is [EnvelopeType.CALL] (MSGR-8.2-ANDROID) and a typing
     * indicator [EnvelopeType.TYPING] (MSGR-3.19-ANDROID) — the relay's push decisions read only this tag.
     */
    private fun fixedTag(content: Content): String? = when (content) {
        is Content.Call -> EnvelopeType.CALL
        is Content.Typing -> EnvelopeType.TYPING
        is Content.NicknameSync -> EnvelopeType.SYNC
        // MSGR-23.2-ANDROID: a story always travels as `story` (the spec's envelope rule); the compose tickets send it.
        is Content.Story -> EnvelopeType.STORY
        else -> null
    }

    /**
     * One encrypt + PUT; [Attempt.retry] repairs the device list before the next one, when one is allowed. A non-null
     * [tag] is every envelope's type ([fixedTag]).
     */
    private fun attempt(
        peerAci: String,
        plaintext: ByteArray,
        timestamp: Long,
        tag: String?,
    ): Attempt {
        val envelopes =
            try {
                devices(peerAci).map { encrypt(SignalProtocolAddress(peerAci, it), plaintext, tag) }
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

    /**
     * The peer's devices with a session that can encrypt: device 1 plus every sub-device, archived ones excluded —
     * and, for this account's own aci, never this device itself (MSGR-7.2-ANDROID).
     */
    private fun devices(peerAci: String): List<Int> = (listOf(PRIMARY_DEVICE_ID) + store.getSubDeviceSessions(peerAci))
        .distinct()
        .sorted()
        .filterNot { device -> selfSync?.let { peerAci == it.ownAci && device == it.ownDeviceId } == true }
        .filter { store.loadSession(SignalProtocolAddress(peerAci, it))?.hasSenderChain() == true }
        .filter { device -> isOwnIdentity(peerAci, store.getIdentity(SignalProtocolAddress(peerAci, device))) }

    private fun encrypt(
        address: SignalProtocolAddress,
        plaintext: ByteArray,
        tag: String?,
    ): OutgoingEnvelope {
        val cipher = SessionCipher(store, address)
        val message = cipher.encrypt(plaintext)
        val type =
            when {
                // MSGR-8.2 / MSGR-3.19-ANDROID: call signaling and typing are tagged `call` / `typing` whatever
                // libsignal's message type (the server's push decisions read the tag); the receiver tells a
                // PreKeySignalMessage from a SignalMessage itself.
                tag != null -> tag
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
     * [own] (MSGR-6.17-ANDROID) requires this device's identity key whether or not [selfSync] names [peerAci].
     */
    private fun fetchBundles(
        peerAci: String,
        device: String,
        own: Boolean = false,
    ): SendFailure? {
        val response =
            execute(HttpRequest(HttpMethod.GET, "/keys/$peerAci/$device", jsonBody = null, authenticated = true))
                ?: return SendFailure.NetworkUnavailable
        if (response.status !in HTTP_OK until HTTP_MULTIPLE_CHOICES) return SendFailure.Rejected(response.status)
        val bundles = parse<KeyBundleResponse>(response) ?: return SendFailure.InvalidResponse
        return try {
            val identity = IdentityKey(unb64(bundles.identityKey))
            if (!isOwnIdentity(peerAci, identity) || (own && identity != store.identityKeyPair.publicKey)) {
                logger?.warn(TAG, "own_device_identity_mismatch")
                return SendFailure.UntrustedIdentity
            }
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

    /**
     * False when [aci] is this account's own (MSGR-7.2-ANDROID) and [identity] is not this device's identity key:
     * linking gives every device of an account the same identity key pair, so a genuine sibling always presents it,
     * and a relay-served device id with any other key would otherwise receive every sentSync copy (TOFU trusts a
     * first-seen address).
     */
    private fun isOwnIdentity(
        aci: String,
        identity: IdentityKey?,
    ): Boolean {
        val sync = selfSync ?: return true
        return aci != sync.ownAci || identity == store.identityKeyPair.publicKey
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
