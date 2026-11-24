package app.msgr.core.messaging

import app.msgr.core.keys.OneTimeKeyBody
import app.msgr.core.keys.SignedKeyBody
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The messaging wire contract (MSGR-1.5-SERVER bundle fetch, MSGR-1.6-SERVER mailbox; checked against msgr-server
// src/keys/routes.ts and src/messages/routes.ts). Field names are the server's JSON keys and must never be renamed.
// Every binary value is base64; a Kyber key travels RAW (see kyberPublicKeyFromWire in PreKeyManager.kt).

/** GET /keys/{aci}/{deviceId or *} reply: the account's identity key and one bundle per served device. */
@Serializable
internal data class KeyBundleResponse(
    val identityKey: String,
    val devices: List<DeviceBundle>,
)

/** One device's bundle. [preKey] is absent once that device's one-time pool is empty. */
@Serializable
internal data class DeviceBundle(
    val deviceId: Int,
    val registrationId: Int,
    val signedPreKey: SignedKeyBody,
    val preKey: OneTimeKeyBody? = null,
    val pqPreKey: SignedKeyBody,
)

/** PUT /messages/{aci} body: one envelope per destination device, all for the same [timestamp]. */
@Serializable
internal data class SubmitMessagesRequest(
    val timestamp: Long,
    val messages: List<OutgoingEnvelope>,
)

/** One device's ciphertext: [type] is an [EnvelopeType] name, [content] base64 of libsignal's serialize(). */
@Serializable
internal data class OutgoingEnvelope(
    val destinationDeviceId: Int,
    val destinationRegistrationId: Int,
    val type: String,
    val content: String,
)

/** 409 reply to PUT /messages: devices the batch left out and devices the account no longer has. */
@Serializable
internal data class MismatchedDevicesResponse(
    val missingDevices: List<Int>,
    val extraDevices: List<Int>,
)

/** 410 reply to PUT /messages: devices whose destinationRegistrationId is out of date (re-registered). */
@Serializable
internal data class StaleDevicesResponse(
    val staleDevices: List<Int>,
)

/** The messaging JSON configuration: absent optionals are omitted, and error envelopes' extra keys are ignored. */
internal val MessagingJson: Json =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

/**
 * The envelope `type` vocabulary of the wire contract. The server never looks inside an envelope; the tag only feeds
 * its push decisions. This client tags every envelope [PREKEY] or [CIPHERTEXT] by libsignal's message type, except call
 * signaling, which is [CALL] whatever the message type (MSGR-8.2-ANDROID), and a typing indicator, which is [TYPING]
 * whatever the message type (MSGR-3.19-ANDROID: the relay wakes no one for it). The receiver accepts either form in
 * both, and still reads a typing document an older peer sent as [PREKEY] or [CIPHERTEXT].
 */
object EnvelopeType {
    const val PREKEY = "prekey"
    const val CIPHERTEXT = "ciphertext"
    const val RECEIPT = "receipt"
    const val TYPING = "typing"
    const val SYNC = "sync"
    const val CALL = "call"

    /**
     * MSGR-23.2-ANDROID (relay enum since MSGR-23.1-SERVER): a story, either libsignal form by its bytes like [CALL];
     * the relay keeps one at most 24 h and wakes for it in the background only, never with an alert.
     */
    const val STORY = "story"
}

/**
 * One envelope as the server delivers it (GET /messages, and the WebSocket frames of MSGR-3.7-ANDROID, which feeds
 * [MessageReceiver.process]): [content] is base64 of the libsignal ciphertext, [timestamp] the sender's PUT
 * timestamp. [sourceAci] / [sourceDeviceId] are null only for sealed-sender envelopes, which this build refuses.
 */
data class IncomingEnvelope(
    val guid: String,
    val type: String,
    val sourceAci: String?,
    val sourceDeviceId: Int?,
    val timestamp: Long,
    val content: String,
    /**
     * The group this envelope was fanned out for (MSGR-6.1-SERVER tags every PUT /groups/{id}/messages envelope); null
     * for 1:1 mail. A tagged envelope is a sender-key message, decrypted by app.msgr.core.groups.GroupReceiver.
     */
    val groupId: String? = null,
) {
    /** Never prints the sender, the ciphertext or the guid (MSGR-3.7-ANDROID: logcat must never carry a guid). */
    override fun toString(): String = "IncomingEnvelope(type=$type)"
}

/**
 * One delivered envelope on the wire (MSGR-3.7-ANDROID): a WebSocket text frame, and each item of a GET /messages
 * page. Field names are msgr-server's deliveredEnvelopeSchema (src/messages/message-store.ts), every one required;
 * [sourceAci] / [sourceDeviceId] are nullable there.
 */
@Serializable
internal data class WireEnvelope(
    val guid: String,
    val type: String,
    val sourceAci: String?,
    val sourceDeviceId: Int?,
    val timestamp: Long,
    val content: String,
    /** MSGR-6.1-SERVER: present only on group fan-out; absent (not null) on 1:1 mail, so it stays optional here. */
    val groupId: String? = null,
) {
    /** The seam value [MessageReceiver] decrypts. */
    fun toIncoming(): IncomingEnvelope {
        val source = sourceAci
        return IncomingEnvelope(guid, type, source, sourceDeviceId, timestamp, content, groupId)
    }

    /** Never prints the sender or the ciphertext (the guid stays out too: it must not reach a log). */
    override fun toString(): String = "WireEnvelope(type=$type)"
}

/** GET /messages reply: up to 100 pending envelopes, oldest first; [more] says older-than-the-rest ones remain. */
@Serializable
internal data class MailboxPage(
    val messages: List<WireEnvelope>,
    val more: Boolean,
)

/** The only frame this client ever sends on the socket: exactly `{"ack":"<guid>"}` (src/delivery/websocket.ts). */
@Serializable
internal data class AckFrame(
    val ack: String,
)

/** PUT /accounts/push body (MSGR-1.8-SERVER src/push/routes.ts, answered 204): this device's push token. */
@Serializable
internal data class PushTokenRequest(
    val platform: String,
    val token: String,
)
