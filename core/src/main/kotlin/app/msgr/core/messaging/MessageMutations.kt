package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.log.Logger

/** What applying a reaction, edit or pin did (MSGR-5.6-ANDROID); a value carrying no content. */
sealed interface MutationResult {
    /** Message [messageId]'s reactions, body or pinned state changed (or already were as asked). */
    data class Applied(
        val messageId: String,
    ) : MutationResult

    /**
     * MSGR-19.4-ANDROID: a reaction (not a remove) newly set or changed its author's emoji on message [messageId],
     * whose author is [targetAuthorAci] (someone other than the reactor). A replayed identical emoji, a reaction to the
     * reactor's own message and a send with detectChange off are [Applied], so they never read as new. Both fields
     * required: the receiver decides from [targetAuthorAci] whether the reaction is to this account's own message.
     */
    data class Reacted(
        val messageId: String,
        val targetAuthorAci: String,
    ) : MutationResult

    /** Refused for [reason]; nothing changed and nothing is kept to retry later. */
    data class Dropped(
        val reason: DropReason,
    ) : MutationResult
}

/** Why a reaction, edit or pin was dropped. Each is logged as its [event] name, never with content. */
enum class DropReason(
    val event: String,
) {
    /** No message in the conversation matches the target's author and timestamp. */
    UnknownTarget("mutation_target_unknown"),

    /** An edit from someone other than the message's author. */
    NotAuthor("edit_rejected_author"),

    /** An edit more than [MessageMutations.EDIT_WINDOW_MS] after the message's sent_at. */
    EditWindowClosed("edit_rejected_window"),

    /** An edit of a message that has no text to replace (a photo, a voice note). */
    NotEditable("edit_rejected_kind"),
}

/**
 * The reaction and edit rules (MSGR-5.6-ANDROID), the SAME code on the receive path ([MessageReceiver]) and the send
 * path ([MessageActions]), so a peer's client cannot get past a rule this device would apply to its own sends:
 *
 * - a reaction from one author replaces that author's previous one on the message; `remove` deletes it;
 * - an edit is accepted only from the target's author and only within [EDIT_WINDOW_MS] of its sent_at (on the
 *   injected [clock]): the body is replaced, edited_at set, and the old body kept in message_edits;
 * - a reaction or edit whose target this device does not hold, or an edit the rules refuse, is DROPPED: nothing
 *   is stored or queued for a later arrival of the target, and the drop is logged as an event name only.
 *
 * Targets are looked up in ONE conversation ([MessageActionStore.findMessage]), so a reaction from one peer can never
 * reach a message in another chat. Blocking; callers serialize as with [MessageStore].
 */
class MessageMutations(
    private val messages: MessageStore,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /**
     * Applies [reaction] by [reactorAci] in [conversationId]: [MutationResult.Reacted] when it set a new or different
     * emoji (MSGR-19.4-ANDROID), [MutationResult.Applied] for a remove or the emoji [reactorAci] already had there.
     * The reactor's previous emoji is read only when it can matter: a set (never a remove), with [detectChange] (false
     * for this account's own sends, which never notify), on a message someone other than [reactorAci] wrote.
     */
    fun applyReaction(
        conversationId: String,
        reactorAci: String,
        reaction: Content.Reaction,
        detectChange: Boolean = true,
    ): MutationResult {
        val target =
            messages.findMessage(conversationId, reaction.targetAuthorAci, reaction.targetTimestamp)
                ?: return drop(DropReason.UnknownTarget)
        val changed =
            if (reaction.remove) {
                messages.removeReaction(target.id, reactorAci)
                false
            } else {
                val reads = detectChange && target.senderAci != reactorAci
                val before =
                    if (reads) {
                        messages.reactions(listOf(target.id))[target.id]?.firstOrNull { it.authorAci == reactorAci }
                    } else {
                        null
                    }
                messages.putReaction(target.id, reactorAci, reaction.emoji)
                reads && before?.emoji != reaction.emoji
            }
        return if (changed) MutationResult.Reacted(target.id, target.senderAci) else MutationResult.Applied(target.id)
    }

    /**
     * Applies [edit] by [editorAci] in [conversationId]. The target is the message sent at
     * [Content.Edit.targetTimestamp] by [editorAci] — an edit names no author, so one from anyone else finds nothing
     * of theirs; [checkEdit] then holds the author and window rules for the found row.
     */
    fun applyEdit(
        conversationId: String,
        editorAci: String,
        edit: Content.Edit,
    ): MutationResult {
        val target =
            messages.findMessage(conversationId, editorAci, edit.targetTimestamp)
                ?: return drop(DropReason.UnknownTarget)
        return applyEdit(target, editorAci, edit.body)
    }

    /** Applies an edit of the known [target] by [editorAci] to [body], under the author and 24 h rules. */
    fun applyEdit(
        target: MessageRow,
        editorAci: String,
        body: String,
    ): MutationResult {
        val now = clock()
        checkEdit(target, editorAci, now)?.let { return drop(it) }
        // A repeated edit (a replayed envelope, or the same text again) changes nothing and keeps no extra history.
        if (target.body != body) messages.applyEdit(target.id, body, now)
        return MutationResult.Applied(target.id)
    }

    private fun drop(reason: DropReason): MutationResult = MutationResult.Dropped(reason).also {
        logger?.warn(TAG, reason.event)
    }

    /** The edit window and what may be edited. */
    companion object {
        /** An edit is accepted up to 24 h after the target's sent_at. */
        const val EDIT_WINDOW_MS = 24L * 60 * 60 * 1000

        /**
         * Why [editorAci] may not edit [target] at [now], or null when it may: the author only, a text only, and
         * no later than [EDIT_WINDOW_MS] after sent_at. The UI asks the same question to show "Edit".
         */
        fun checkEdit(
            target: MessageRow,
            editorAci: String,
            now: Long,
        ): DropReason? = when {
            target.senderAci != editorAci -> DropReason.NotAuthor
            target.kind != MessageKind.Text -> DropReason.NotEditable
            now - target.sentAt > EDIT_WINDOW_MS -> DropReason.EditWindowClosed
            else -> null
        }

        private const val TAG = "msgr.mutations"
    }
}
