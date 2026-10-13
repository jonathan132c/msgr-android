package app.msgr.core.content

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
    ) : Content {
        override fun toString(): String = "Text(timestamp=$timestamp)"
    }

    /** A delivery or read receipt for the sender's own messages, named by their [timestamps]. */
    data class Receipt(
        val type: ReceiptType,
        val timestamps: List<Long>,
    ) : Content

    /** The peer started or stopped typing. */
    data class Typing(
        val action: TypingAction,
        val timestamp: Long,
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
     * A document this build cannot read: an unknown [kind] (null when the document had none), another version, or
     * malformed JSON. Stored as an "Unsupported message" row — never dropped, never an exception.
     */
    data class Unsupported(
        val kind: String?,
    ) : Content
}

/** A quoted earlier message: its timestamp, author and (an excerpt of) its text. */
data class Quote(
    val timestamp: Long,
    val authorAci: String,
    val text: String,
) {
    override fun toString(): String = "Quote(timestamp=$timestamp)"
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
