package app.msgr.core.content

import app.msgr.core.profile.ProfileKey

/**
 * The content document (MSGR-3.6-ANDROID): what two msgr clients put INSIDE the ciphertext. The same bytes are
 * produced by Android and iOS ([ContentCodec], docs/content-schema.md), so a message sent from one renders on the
 * other. Plain values so every rule about them is unit-tested on the JVM.
 *
 * Every variant overrides toString so a body, quote or nested document can never reach a log line by accident.
 */
sealed interface Content {
    /** A text message: [body] sent at [timestamp] (ms), optionally quoting an earlier message. */
    data class Text(
        val timestamp: Long,
        val body: String,
        val quote: Quote? = null,
        /** The chat's disappearing-message timer at send time; null when the sender sent none. */
        val expireTimerSeconds: Int? = null,
        /** The sender's profile key, shared in its first message to this peer (MSGR-2.8-ANDROID); never printed. */
        val profileKey: ProfileKey? = null,
        /**
         * The ACIs a group message mentions (MSGR-6.2-ANDROID), in the order picked; empty for none. A receiver whose
         * own ACI is listed shows the "@" badge on the chat-list row and "@you" in its preview.
         */
        val mentions: List<String> = emptyList(),
        /**
         * The link preview the SENDER generated for one https link in [body] (MSGR-5.12-ANDROID); null for none.
         * Written after `mentions` and before `profileKey`. A receiver keeps it only when its url is exactly one of the
         * body's links, and never fetches the linked site: the thumbnail is an ordinary encrypted attachment.
         */
        val linkPreview: LinkPreview? = null,
        /**
         * The story this text replies to (MSGR-23.5-ANDROID; iOS MSGR-23.6 owns the send side's bytes); null for
         * none. A document carrying it is written in the sorted-key form of the `story-reply` vector
         * (docs/content-schema.md).
         */
        val storyContext: StoryContext? = null,
        /**
         * MSGR-33.9-ANDROID: the sender's screenshot requirement of the receiver was on when this text was sent, so a
         * peer that lost its state relearns it. Written last and only when true; a text without it never clears a
         * stored requirement (docs/content-schema.md "Screenshot privacy").
         */
        val blockScreenshotters: Boolean = false,
    ) : Content {
        override fun toString(): String = "Text(timestamp=$timestamp, story=${storyContext != null})"
    }

    /**
     * MSGR-33.9-ANDROID: the SENDER's requirement of the other person in a direct chat — [blockScreenshotters] true
     * means "your device must block screenshots to open this chat". Sent 1:1 to the peer's devices and as a sentSync
     * to the sender's own others; a receiver keeps the newest [timestamp] per chat and direction. Sorted-key form
     * (docs/content-schema.md `screenshot-policy`); toString prints the timestamp only.
     */
    data class ScreenshotPolicy(
        val timestamp: Long,
        val blockScreenshotters: Boolean,
    ) : Content {
        override fun toString(): String = "ScreenshotPolicy(timestamp=$timestamp)"
    }

    /**
     * MSGR-33.9-ANDROID: lock feedback for a direct chat — whether the sending device is [locked] (it allows
     * screenshots in a chat that requires blocking them). Sent 1:1 to the peer's devices only: never as a sentSync,
     * never in a group. Sorted-key form (docs/content-schema.md `screenshot-lock`).
     */
    data class ScreenshotLock(
        val timestamp: Long,
        val locked: Boolean,
    ) : Content {
        override fun toString(): String = "ScreenshotLock(timestamp=$timestamp)"
    }

    /** A delivery or read receipt for the sender's own messages, named by their [timestamps]. */
    data class Receipt(
        val type: ReceiptType,
        val timestamps: List<Long>,
    ) : Content

    /**
     * The peer started or stopped typing. [groupId] (MSGR-22.1-ANDROID) names the group conversation it was typed in;
     * null is a 1:1 signal. Optional on the wire, written after `timestamp` only when present.
     */
    data class Typing(
        val action: TypingAction,
        val timestamp: Long,
        val groupId: String? = null,
    ) : Content

    /** The chat's disappearing-message timer changed to [expireTimerSeconds] (0 = off). */
    data class TimerUpdate(
        val timestamp: Long,
        val expireTimerSeconds: Int,
    ) : Content

    /**
     * The sender's own copy of a message it sent to [destinationAci], for its other devices. [content] is the
     * original content document's canonical JSON, kept verbatim ([ContentCodec.decodeJson] reads it).
     */
    data class SentSync(
        val destinationAci: String,
        val timestamp: Long,
        val content: String,
    ) : Content {
        override fun toString(): String = "SentSync(timestamp=$timestamp)"
    }

    /**
     * The sender's own copy of a message it sent to GROUP [groupId] (MSGR-3.22-ANDROID; iOS MSGR-6.19-IOS "Group sent
     * sync": kind `sentSync` with a `groupId` and no `destinationAci`; msgr-desktop MSGR-6.20: kind `groupSentSync`).
     * [content] is the nested group document verbatim. No peer is named, so it can never be filed as a 1:1 chat.
     */
    data class GroupSentSync(
        val groupId: String,
        val timestamp: Long,
        val content: String,
    ) : Content {
        override fun toString(): String = "GroupSentSync(timestamp=$timestamp)"
    }

    /**
     * One or more attachments (MSGR-5.4-ANDROID): photos, files, a voice note (contentType audio/mp4 with a duration)
     * or a view-once photo. Each [AttachmentPointer] names an encrypted blob and carries the key that opens it — which
     * is why it only ever travels inside this Signal-encrypted document.
     */
    data class Attachment(
        val timestamp: Long,
        val attachments: List<AttachmentPointer>,
        /** The chat's disappearing-message timer at send time; null when the sender sent none. */
        val expireTimerSeconds: Int? = null,
        /** The sender's profile key, shared in its first message to this peer (MSGR-2.8-ANDROID); never printed. */
        val profileKey: ProfileKey? = null,
        /** MSGR-6.14-ANDROID: the optional caption iOS sends (MSGR-6.12-IOS's vector carries one); never printed. */
        val body: String? = null,
        /**
         * MSGR-6.14-ANDROID: the group this attachment fans out to (MSGR-6.12-IOS); null for a 1:1 attachment. Present,
         * the document is written in iOS's sorted-key form, and a receiver files it only in that same group.
         */
        val groupId: String? = null,
    ) : Content {
        override fun toString(): String = "Attachment(timestamp=$timestamp, count=${attachments.size})"
    }

    /**
     * A group's 32-byte state key and the [revision] it was issued at (MSGR-6.2-ANDROID), sent 1:1 to each member: the
     * key opens the group's stateCiphertext (name, description, avatar, timer — app.msgr.core.groups.GroupStateCipher),
     * which the relay stores but cannot read. Holds a key, so equality compares bytes and toString prints the id only.
     */
    data class GroupKey(
        val groupId: String,
        val key: ByteArray,
        val revision: Int,
    ) : Content {
        override fun equals(other: Any?): Boolean = other is GroupKey &&
            groupId == other.groupId &&
            key.contentEquals(other.key) &&
            revision == other.revision

        override fun hashCode(): Int {
            val idAndKey = groupId.hashCode() * CONTENT_HASH + key.contentHashCode()
            return idAndKey * CONTENT_HASH + revision
        }

        override fun toString(): String = "GroupKey(revision=$revision)"
    }

    /**
     * The sender's libsignal SenderKeyDistributionMessage for group [groupId] (MSGR-6.2-ANDROID), sent 1:1 to each
     * member device; [distributionMessage] is its serialize() bytes, which GroupSessionBuilder.process reads.
     */
    data class SenderKeyDistribution(
        val groupId: String,
        val distributionMessage: ByteArray,
    ) : Content {
        override fun equals(other: Any?): Boolean = other is SenderKeyDistribution &&
            groupId == other.groupId &&
            distributionMessage.contentEquals(other.distributionMessage)

        override fun hashCode(): Int = groupId.hashCode() * CONTENT_HASH + distributionMessage.contentHashCode()

        override fun toString(): String = "SenderKeyDistribution"
    }

    /**
     * MSGR-33.13-ANDROID: an admin disbanded group [groupId] at [timestamp] (sent 1:1 after the relay's DELETE
     * /groups/{id} answered 204). Never acted on alone: the receiver confirms with GET /groups/{id} and wipes only on
     * 404. Written in sorted-key form (docs/content-schema.md `group-disband`); toString never prints the id.
     */
    data class GroupDisband(
        val groupId: String,
        val timestamp: Long,
    ) : Content {
        override fun toString(): String = "GroupDisband(timestamp=$timestamp)"
    }

    /**
     * A reaction (MSGR-5.6-ANDROID) to the message [targetAuthorAci] sent at [targetTimestamp]: [emoji] replaces the
     * reactor's previous one on that message, and [remove] deletes it instead. The reactor is the envelope's sender.
     *
     * [story] (MSGR-23.5-ANDROID) means the target is the STORY [targetAuthorAci] posted at [targetTimestamp], never a
     * message row; such a document also carries the reaction's own send time [timestamp] and is written in the
     * sorted-key form of iOS's `story-reaction` vector. A message reaction keeps its MSGR-5.6 bytes ([timestamp] null).
     */
    data class Reaction(
        val targetTimestamp: Long,
        val targetAuthorAci: String,
        val emoji: String,
        val remove: Boolean = false,
        val story: Boolean = false,
        val timestamp: Long? = null,
    ) : Content {
        override fun toString(): String = "Reaction(targetTimestamp=$targetTimestamp, remove=$remove, story=$story)"
    }

    /**
     * An edit (MSGR-5.6-ANDROID) of the sender's own message sent at [targetTimestamp]: its text becomes [body]. The
     * author is the envelope's sender, so the document names no aci; only the author, within 24 h, may edit.
     */
    data class Edit(
        val targetTimestamp: Long,
        val body: String,
    ) : Content {
        override fun toString(): String = "Edit(targetTimestamp=$targetTimestamp)"
    }

    /** Pins (or, with [unpin], unpins) the message [targetAuthorAci] sent at [targetTimestamp] (MSGR-5.6-ANDROID). */
    data class Pin(
        val targetTimestamp: Long,
        val targetAuthorAci: String,
        val unpin: Boolean = false,
    ) : Content

    /**
     * One 1:1 call signaling message (MSGR-8.2-ANDROID; field order is docs/content-schema.md's `call` kind): an
     * [CallMessageType.Offer] or [CallMessageType.Answer] carries the WebRTC [sdp] — including its DTLS fingerprint,
     * which is why it only ever travels inside this Signal-encrypted document — an [CallMessageType.Ice] batch carries
     * [candidates], and a [CallMessageType.Hangup] may say why ([reason]). Sent under envelope type `call`.
     *
     * toString prints neither the SDP nor a candidate: both name this device's network addresses.
     */
    data class Call(
        val callId: String,
        val type: CallMessageType,
        val sdp: String? = null,
        val candidates: List<IceCandidate>? = null,
        val video: Boolean = false,
        val reason: CallEndReason? = null,
    ) : Content {
        override fun toString(): String = "Call(type=${type.wire}, video=$video, reason=${reason?.wire})"
    }

    /**
     * An account-state document (MSGR-18.4-ANDROID; field order is docs/content-schema.md's `nicknameSync` kind): the
     * private [nickname] this account gave [peerAci] at [timestamp] (ms), "" when it was removed. It travels ONLY to
     * this account's own other devices, as the top-level document of `sync` envelopes, and is never sent to the peer;
     * a receiver applies it only from its own aci and keeps the newest timestamp per peer.
     *
     * toString prints flags only: the nickname is what the user calls someone and never reaches a log line.
     */
    data class NicknameSync(
        val timestamp: Long,
        val peerAci: String,
        val nickname: String,
    ) : Content {
        /** True when this document removes the nickname rather than setting one. */
        val removed: Boolean get() = nickname.isEmpty()

        override fun toString(): String = "NicknameSync(timestamp=$timestamp, removed=$removed)"
    }

    /**
     * A story (MSGR-23.2-ANDROID; field order is docs/content-schema.md's `story` kind): posted at [timestamp] (ms),
     * which with the author's aci identifies it. Exactly one of [text] or [attachment] is set — a document carrying
     * both, or neither, is unreadable ([StoryJson]). [caption], [linkUrl] (https only) and [groupId] (a group story)
     * are optional. Sent under envelope type `story`; a viewer deletes it at min(timestamp, received) + 24 h.
     *
     * toString prints flags only: a story's text, caption, link and pointer are content and never reach a log line.
     */
    data class Story(
        val timestamp: Long,
        val text: StoryText? = null,
        val attachment: AttachmentPointer? = null,
        val caption: String? = null,
        val linkUrl: String? = null,
        val groupId: String? = null,
    ) : Content {
        init {
            require((text == null) != (attachment == null)) { "a story carries exactly one of text or attachment" }
        }

        override fun toString(): String {
            val parts = "text=${text != null}, attachment=${attachment != null}, group=${groupId != null}"
            return "Story(timestamp=$timestamp, $parts)"
        }
    }

    /**
     * A document this build cannot read: an unknown [kind] (null when the document had none), another version, or
     * malformed JSON. Stored as an "Unsupported message" row — never dropped, never an exception.
     */
    data class Unsupported(
        val kind: String?,
    ) : Content
}

/** The multiplier the byte-holding content kinds' hashCodes combine fields with. */
private const val CONTENT_HASH = 31

/** A quoted earlier message: its timestamp, author and (an excerpt of) its text. */
/**
 * The story a text replies to (MSGR-23.5-ANDROID): its author's lowercase-UUID ACI and its content timestamp, so the
 * receiver can find its own story without the reply ever naming anyone else. Ids only, so the default toString is safe.
 */
data class StoryContext(
    val authorAci: String,
    val timestamp: Long,
)

data class Quote(
    val timestamp: Long,
    val authorAci: String,
    val text: String,
) {
    override fun toString(): String = "Quote(timestamp=$timestamp)"
}

/**
 * A link preview inside a `text` document (MSGR-5.12-ANDROID; field order is docs/content-schema.md's `linkPreview`):
 * the https [url] it describes — exactly one of the body's links — the page's [title] and [description] as inert plain
 * text, and an optional [image]: a re-encoded thumbnail uploaded as an ordinary encrypted attachment, so a receiver
 * downloads it from the relay and never from the linked site or a third-party image host.
 *
 * toString prints presence flags only: the url, title and description are message content and never reach a log.
 */
data class LinkPreview(
    val url: String,
    val title: String? = null,
    val description: String? = null,
    val image: AttachmentPointer? = null,
) {
    override fun toString(): String {
        val parts = "title=${title != null}, description=${description != null}, image=${image != null}"
        return "LinkPreview($parts)"
    }

    /** The bounds every preview obeys, on the wire and when generated (docs/content-schema.md `linkPreview`). */
    companion object {
        /** The longest `url`, in UTF-16 chars. */
        const val MAX_URL_CHARS = 2_048

        /** The longest `title`, in UTF-16 chars. */
        const val MAX_TITLE_CHARS = 200

        /** The longest `description`, in UTF-16 chars. */
        const val MAX_DESCRIPTION_CHARS = 500

        /** The largest thumbnail, in plaintext bytes (the pointer's `size`): 5 MiB. */
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024

        /** True when [url] starts with `https://` in any case: the only scheme a preview describes. */
        fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)
    }
}

/**
 * A text story's face (MSGR-23.2-ANDROID; docs/content-schema.md `story`): [body] drawn on [background] (one of
 * [BACKGROUNDS]) in [font]. toString prints the style only: the body is content.
 */
data class StoryText(
    val body: String,
    val background: String,
    val font: StoryFont,
) {
    init {
        require(background in BACKGROUNDS) { "background is not one of the six story colours" }
    }

    override fun toString(): String = "StoryText(background=$background, font=${font.wire})"

    /** The spec table's closed background enum. */
    companion object {
        /** The six background colours a text story may name, exactly as written on the wire. */
        val BACKGROUNDS: List<String> = listOf("#3E6B14", "#1F5F8B", "#6B3FA0", "#B4532A", "#1C2226", "#A8325E")
    }
}

/** A text story's three typefaces, with their wire names. */
enum class StoryFont(
    val wire: String,
) {
    Display("display"),
    Body("body"),
    Mono("mono"),
}

/** The two receipt types, with their wire names. */
enum class ReceiptType(
    val wire: String,
) {
    Delivery("delivery"),
    Read("read"),
}

/** The two typing actions, with their wire names. */
enum class TypingAction(
    val wire: String,
) {
    Started("started"),
    Stopped("stopped"),
}

/**
 * Where one attachment's ciphertext lives and how to open it (MSGR-5.4-ANDROID; field order and encoding are
 * docs/content-schema.md's `attachment` kind). [key] (32 bytes), [nonce] (12-byte base nonce) and [digest] (SHA-256 of
 * the whole ciphertext) are the chunked-AEAD contract's inputs (app.msgr.core.attachments.AttachmentCipher); [size] is
 * the PLAINTEXT byte count; [durationMs] travels as `duration`.
 *
 * Holds ByteArrays, so equality compares their contents, and toString prints neither them nor the file name.
 */
data class AttachmentPointer(
    val attachmentId: String,
    val key: ByteArray,
    val nonce: ByteArray,
    val digest: ByteArray,
    val size: Long,
    val contentType: String,
    val fileName: String? = null,
    val durationMs: Long? = null,
    val viewOnce: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val expireAfterSendSeconds: Int? = null,
) {
    /**
     * True for an image/\* attachment (a photo). MIME types are case-insensitive, and [isGif] ignores case, so this
     * does too (MSGR-11.68-ANDROID): every GIF is also an image and gets the photo rules.
     */
    val isImage: Boolean get() = contentType.startsWith(IMAGE_PREFIX, ignoreCase = true)

    val isVideo: Boolean get() = contentType.startsWith("video/", ignoreCase = true)

    /**
     * True for a GIF the conversation plays animated (MSGR-5.14-ANDROID): image/gif, no larger than [MAX_GIF_BYTES].
     * The type travels only inside the encrypted content document, so this is the sender's claim — the receiver still
     * checks the decrypted bytes before decoding them. Playback decodes from memory, so an oversized one is shown as
     * a still photo instead. A GIF is also [isImage], so every photo rule (previews, view-once, the viewer) applies.
     */
    val isGif: Boolean get() = contentType.equals(GIF_CONTENT_TYPE, ignoreCase = true) && size <= MAX_GIF_BYTES

    /**
     * True for a voice note: audio/mp4 with a duration, no larger than [MAX_VOICE_BYTES]. The sender's pointer alone
     * claims a row is a voice note and playback holds it in memory, so an oversized one is shown as a file instead.
     */
    val isVoice: Boolean get() = contentType == VOICE_CONTENT_TYPE && durationMs != null && size <= MAX_VOICE_BYTES

    override fun equals(other: Any?): Boolean = other is AttachmentPointer &&
        attachmentId == other.attachmentId &&
        key.contentEquals(other.key) &&
        nonce.contentEquals(other.nonce) &&
        digest.contentEquals(other.digest) &&
        size == other.size &&
        contentType == other.contentType &&
        fileName == other.fileName &&
        durationMs == other.durationMs &&
        viewOnce == other.viewOnce &&
        width == other.width &&
        height == other.height &&
        expireAfterSendSeconds == other.expireAfterSendSeconds

    override fun hashCode(): Int {
        var result = attachmentId.hashCode()
        result = HASH * result + key.contentHashCode()
        result = HASH * result + nonce.contentHashCode()
        result = HASH * result + digest.contentHashCode()
        result = HASH * result + size.hashCode()
        result = HASH * result + contentType.hashCode()
        result = HASH * result + viewOnce.hashCode()
        result = HASH * result + expireAfterSendSeconds.hashCode()
        return result
    }

    /** No key, nonce, digest or file name: a pointer opens the attachment, so none of it may reach a log line. */
    override fun toString(): String = "AttachmentPointer(size=$size, contentType=$contentType, viewOnce=$viewOnce)"

    /** The content types and limits the attachment rules name. */
    companion object {
        /** A voice note's content type (AAC in MPEG-4). */
        const val VOICE_CONTENT_TYPE = "audio/mp4"

        /** The largest voice note played (16 MiB: hours of AAC voice); playback reads the whole note into memory. */
        const val MAX_VOICE_BYTES = 16L * 1024 * 1024

        /**
         * True when [id] is one safe URL path segment (letters, digits, `-`, `_`; 1 to 128 characters). A received id
         * is peer input that goes into an authenticated request path, so `/`, `.`, `?`, `#` and `%` are refused.
         */
        fun isSafeId(id: String): Boolean = SAFE_ID.matches(id)

        private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,128}")

        /** The content type every re-encoded photo is sent as. */
        const val JPEG_CONTENT_TYPE = "image/jpeg"

        /** The content type a GIF is sent as, unchanged (MSGR-5.14-ANDROID: a GIF is not re-encoded). */
        const val GIF_CONTENT_TYPE = "image/gif"

        /** The largest GIF played animated (16 MiB, like a voice note): playback holds the whole file in memory. */
        const val MAX_GIF_BYTES = 16L * 1024 * 1024
        const val VIDEO_MAX_SECONDS = 86_400
        private const val IMAGE_PREFIX = "image/"
        private const val HASH = 31
    }
}
