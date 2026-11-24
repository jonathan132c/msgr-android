package app.msgr.core.chatlist

import app.msgr.core.messaging.TypingScope
import app.msgr.core.profile.ContactTitle

/**
 * What a chat-list row says while someone types in it (MSGR-22.1-ANDROID), as a form rather than a sentence: :app maps
 * each form onto its localized string resource, so the copy stays translatable and this choice stays pure JVM.
 */
sealed interface TypingLabel {
    /** A direct conversation: "typing". */
    data object Direct : TypingLabel

    /** One group member: "<first> is typing". */
    data class One(
        val first: String,
    ) : TypingLabel

    /** Two group members, in the order they started: "<first> and <second> are typing". */
    data class Two(
        val first: String,
        val second: String,
    ) : TypingLabel

    /** Three or more group members: "<count> people are typing". */
    data class Many(
        val count: Int,
    ) : TypingLabel
}

/**
 * The chat list's typing rules (MSGR-22.1-ANDROID): which rows may show typing, and what each says. Pure, so the
 * gating matrix and the group copy unit-test without a device; the screen only draws what [labels] returns.
 */
object ChatListTyping {
    /**
     * Whether [row] may show typing at all: never while typing_indicators ([indicatorsOn]) is off, and never for a
     * blocked, muted or request conversation — even when someone's entry for it is non-empty.
     */
    fun shows(
        row: ConversationRow,
        indicatorsOn: Boolean,
    ): Boolean = indicatorsOn && !row.blocked && !row.muted && !row.request

    /**
     * [row]'s label for [typers] (acis in the order they started), or null when no one types. A group names members by
     * the first word of their contact title ([titleOf] null = [ContactTitle.UNKNOWN]), as the group's system rows do.
     */
    fun label(
        row: ConversationRow,
        typers: List<String>,
        titleOf: (aci: String) -> String?,
    ): TypingLabel? {
        val first = { aci: String -> ContactTitle.firstName(titleOf(aci) ?: ContactTitle.UNKNOWN) }
        return when {
            typers.isEmpty() -> null
            row.kind != ConversationKind.Group -> TypingLabel.Direct
            typers.size == 1 -> TypingLabel.One(first(typers[0]))
            typers.size == 2 -> TypingLabel.Two(first(typers[0]), first(typers[1]))
            else -> TypingLabel.Many(typers.size)
        }
    }

    /**
     * Every row of [rows] that shows typing now, by row id: [snapshot] is the shared typing map's read (scope ->
     * typers), gated per row by [shows]. A row missing from the result shows its normal preview (or draft).
     */
    fun labels(
        rows: List<ConversationRow>,
        snapshot: Map<TypingScope, List<String>>,
        indicatorsOn: Boolean,
        titleOf: (aci: String) -> String?,
    ): Map<String, TypingLabel> {
        if (!indicatorsOn || snapshot.isEmpty()) return emptyMap()
        return rows
            .filter { shows(it, indicatorsOn) }
            .mapNotNull { row ->
                val typers = TypingScope.of(row)?.let { snapshot[it] }.orEmpty()
                label(row, typers, titleOf)?.let { row.id to it }
            }.toMap()
    }
}
