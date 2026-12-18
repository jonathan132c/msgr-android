package app.msgr.core.messaging

import app.msgr.core.content.Content
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.message.PreKeySignalMessage

// MessageReceiver's stateless reads of an envelope and its content, split out of MessageReceiver.kt for the file-size
// cap (same package, same rules; ReceiveResult.kt's pattern).

/**
 * The PreKeySignalMessage an envelope of [type] carries, or null for a SignalMessage. A `call` envelope
 * (MSGR-8.2-ANDROID) or a `typing` envelope (MSGR-3.19-ANDROID) may carry either: the first one to a peer opens
 * the session, so it is a PreKeySignalMessage exactly when its bytes parse as one.
 */
internal fun preKeyMessage(
    type: String,
    bytes: ByteArray,
): PreKeySignalMessage? = when (type) {
    EnvelopeType.PREKEY -> PreKeySignalMessage(bytes)
    EnvelopeType.CALL, EnvelopeType.TYPING, EnvelopeType.SYNC, EnvelopeType.STORY -> preKeyMessageOrNull(bytes)
    else -> null
}

/**
 * [bytes] as a PreKeySignalMessage, or null when they are not one (then they are read as a SignalMessage, whose
 * protobuf the PreKeySignalMessage parser refuses: field 1 differs in wire type). Parsing changes no state.
 */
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

/** What MessageReceiver's decrypt step produced: the plaintext, or the typed reason it failed. */
internal sealed interface Decrypted {
    class Bytes(
        val bytes: ByteArray,
    ) : Decrypted

    class Failed(
        val reason: DecryptFailure,
    ) : Decrypted
}

/** One view-once image is a ViewOnce row, one voice note a Voice row; anything else is an Attachment row. */
internal fun attachmentKind(document: Content.Attachment): MessageKind {
    val single = document.attachments.singleOrNull()
    return when {
        single != null && single.viewOnce && single.isImage -> MessageKind.ViewOnce
        single != null && single.isVoice -> MessageKind.Voice
        else -> MessageKind.Attachment
    }
}

/** When the content says it was sent, so a change notice sorts with it; else [envelopeTimestamp] or [now]. */
internal fun Content.sentAt(
    envelopeTimestamp: Long,
    now: Long,
): Long = when (this) {
    is Content.Text -> timestamp
    is Content.TimerUpdate -> timestamp
    is Content.SentSync -> timestamp
    is Content.Attachment -> timestamp
    is Content.Story -> timestamp
    // MSGR-33.9-ANDROID: the screenshot documents carry their own send time (a change notice sorts with it).
    is Content.ScreenshotPolicy -> timestamp
    is Content.ScreenshotLock -> timestamp
    is Content.Unsupported -> envelopeTimestamp
    // Typing, receipts, the group documents, reactions, edits, pins, call signaling and account state
    // (MSGR-18.4-ANDROID's nicknameSync) carry no sent time of their own.
    else -> now
}

/** Content that can create a row in a direct chat, after routing group envelopes separately. */
internal val Content.isDirectChatMessage: Boolean
    get() = when (this) {
        is Content.Text, is Content.Attachment, is Content.TimerUpdate, is Content.Unsupported -> true
        else -> false
    }
