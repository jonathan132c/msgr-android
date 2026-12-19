package app.msgr.core.content

/**
 * The log tag of an unreadable document's `kind` (MSGR-3.22-ANDROID). A peer controls that string, so it is NEVER
 * logged as sent: the tag is one of a closed set — a [ContentCodec] `KIND_*` wire name this build knows — or `none`
 * (the document had no kind) or `unknown` (any other string). The logger carries event names only, never content.
 */
object UnsupportedKinds {
    private val known: Set<String> =
        setOf(
            ContentCodec.KIND_TEXT,
            ContentCodec.KIND_RECEIPT,
            ContentCodec.KIND_TYPING,
            ContentCodec.KIND_TIMER_UPDATE,
            ContentCodec.KIND_SENT_SYNC,
            ContentCodec.KIND_GROUP_SENT_SYNC,
            ContentCodec.KIND_ATTACHMENT,
            ContentCodec.KIND_GROUP_KEY,
            ContentCodec.KIND_SENDER_KEY_DISTRIBUTION,
            ContentCodec.KIND_REACTION,
            ContentCodec.KIND_EDIT,
            ContentCodec.KIND_PIN,
            ContentCodec.KIND_CALL,
            ContentCodec.KIND_NICKNAME_SYNC,
            ContentCodec.KIND_STORY,
            ContentCodec.KIND_GROUP_DISBAND,
            ContentCodec.KIND_SCREENSHOT_POLICY,
            ContentCodec.KIND_SCREENSHOT_LOCK,
        )

    /** The tag for [kind]: itself when it is a known wire name, `none` when null, else `unknown`. */
    fun tag(kind: String?): String = when {
        kind == null -> "none"
        kind in known -> kind
        else -> "unknown"
    }

    /** The second log event an unreadable document raises, beside the plain `content_unsupported`. */
    fun event(kind: String?): String = "content_unsupported_${tag(kind)}"
}
