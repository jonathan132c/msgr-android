package app.msgr.core.messaging

import app.msgr.core.chatlist.MessagePreview
import app.msgr.core.content.Content
import app.msgr.core.log.Logger

/**
 * The pin rule (MSGR-5.6-ANDROID), shared by the receive path ([MessageReceiver]) and the send path
 * ([MessageActions]): at most [MAX_PINS] pins per conversation, and pinning one more unpins the OLDEST (by
 * pinned_at, on the injected [clock]). A pin or unpin whose target this device does not hold is dropped and logged as
 * an event name only. Blocking; callers serialize as with [MessageStore].
 */
class Pins(
    private val messages: MessageStore,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Applies [pin] in [conversationId]: its target is looked up there by author and timestamp. */
    fun apply(
        conversationId: String,
        pin: Content.Pin,
    ): MutationResult {
        val target = messages.findMessage(conversationId, pin.targetAuthorAci, pin.targetTimestamp)
        if (target == null) {
            logger?.warn(TAG, DropReason.UnknownTarget.event)
            return MutationResult.Dropped(DropReason.UnknownTarget)
        }
        return if (pin.unpin) unpin(target) else pin(target)
    }

    /** Pins [target] in its conversation, evicting the oldest pins beyond [MAX_PINS]. */
    fun pin(target: MessageRow): MutationResult {
        messages.putPin(target.conversationId, target.id, clock())
        val pins = messages.pins(target.conversationId)
        // Oldest first, so the overflow is the front; the pin just made is never part of it unless clocks went back.
        val overflow = (pins.size - MAX_PINS).coerceAtLeast(0)
        pins.take(overflow).forEach { messages.removePin(it.conversationId, it.messageId) }
        return MutationResult.Applied(target.id)
    }

    /** Unpins [target]; unpinning a message that is not pinned changes nothing. */
    fun unpin(target: MessageRow): MutationResult {
        messages.removePin(target.conversationId, target.id)
        return MutationResult.Applied(target.id)
    }

    /** The cap. */
    companion object {
        /** At most this many pinned messages per conversation. */
        const val MAX_PINS = 3
        private const val TAG = "msgr.pins"
    }
}

/**
 * The conversation's pinned banner (MSGR-5.6-ANDROID): "Pinned: <text> · N of M". [entries] are the pins newest
 * first, so a fresh banner shows the latest pin as 1 of M; tapping it ([next]) cycles N and the screen scrolls to
 * [current]'s message. Plain value: render-only code in :app draws it.
 */
data class PinnedBannerModel(
    val entries: List<Entry>,
    val index: Int = 0,
) {
    init {
        require(entries.isNotEmpty()) { "a banner needs a pin" }
        require(index in entries.indices) { "index $index outside ${entries.size} pins" }
    }

    /** One pinned message: its id (to scroll to) and the text the banner shows for it. */
    data class Entry(
        val messageId: String,
        val text: String,
    ) {
        override fun toString(): String = "Entry(messageId=$messageId)"
    }

    /** The pin shown now. */
    val current: Entry get() = entries[index]

    /** N: the shown pin's 1-based position. */
    val position: Int get() = index + 1

    /** M: how many pins there are. */
    val count: Int get() = entries.size

    /** The banner line, "Pinned: <text> · N of M". */
    val text: String get() = "Pinned: ${current.text} · $position of $count"

    /** The banner after a tap: the next pin, wrapping from M back to 1. */
    fun next(): PinnedBannerModel = copy(index = (index + 1) % entries.size)

    /** Positions only: the text is message content. */
    override fun toString(): String = "PinnedBannerModel($position of $count)"

    /** Building one from the stored pins. */
    companion object {
        /** What a pinned voice note reads as on the banner. */
        const val VOICE_TEXT = "Voice message"

        /**
         * The banner for [pins] (any order) whose messages [message] resolves, newest pin first; null when none of
         * them resolves. [currentMessageId] keeps the shown pin across a re-read when it is still pinned.
         */
        fun of(
            pins: List<StoredPin>,
            message: (String) -> MessageRow?,
            currentMessageId: String? = null,
        ): PinnedBannerModel? {
            val entries =
                pins
                    .sortedWith(compareByDescending<StoredPin> { it.pinnedAt }.thenBy { it.messageId })
                    .mapNotNull { pin -> message(pin.messageId)?.let { Entry(it.id, textOf(it)) } }
            if (entries.isEmpty()) return null
            val index = entries.indexOfFirst { it.messageId == currentMessageId }.coerceAtLeast(0)
            return PinnedBannerModel(entries, index)
        }

        /** The banner text of [row]: its body, or what its chat-list preview calls it. */
        fun textOf(row: MessageRow): String = when (row.kind) {
            MessageKind.Text -> row.body.orEmpty()
            MessageKind.Voice -> VOICE_TEXT
            else -> MessagePreview.of(row, null)?.text?.ifEmpty { MessagePreview.VIEW_ONCE_TEXT }.orEmpty()
        }
    }
}
