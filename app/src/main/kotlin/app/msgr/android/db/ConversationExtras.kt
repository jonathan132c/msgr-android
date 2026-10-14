package app.msgr.android.db

import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction

/**
 * What the conversation screen shows besides the rows themselves (MSGR-5.6-ANDROID): the reactions on the rows in
 * its window, by message id, and the conversation's pins (oldest first) with the messages they name.
 */
data class ConversationExtras(
    val reactions: Map<String, List<StoredReaction>> = emptyMap(),
    val pins: List<StoredPin> = emptyList(),
    val pinnedRows: List<MessageRow> = emptyList(),
) {
    /** Counts only: reactions and pinned rows are message content. */
    override fun toString(): String = "ConversationExtras(reactions=${reactions.size}, pins=${pins.size})"
}
