package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction

/** The composer's cadence: a `started` is repeated at most this often while the text keeps changing (MSGR-3.6). */
const val TYPING_SEND_INTERVAL_MS = 10_000L

/**
 * How long a received `started` counts with no further signal (MSGR-22.1-ANDROID; it replaced MSGR-3.6's 10 s): the
 * sender repeats every [TYPING_SEND_INTERVAL_MS], so 15 s survives one late repeat without the indicator flickering.
 */
const val TYPING_CLEAR_MS = 15_000L

/**
 * The conversation a typing signal belongs to (MSGR-22.1-ANDROID): a 1:1 conversation is named by its peer's aci (one
 * direct conversation per aci), a group conversation by its group id — which is also that conversation's row id. So
 * the receiver never needs a store lookup to file a signal, and a signal from someone with no conversation simply
 * belongs to no row the list draws.
 */
sealed interface TypingScope {
    /** The 1:1 conversation with [peerAci]. */
    data class Direct(
        val peerAci: String,
    ) : TypingScope

    /** The group conversation of [groupId]. */
    data class Group(
        val groupId: String,
    ) : TypingScope

    companion object {
        /** [row]'s scope: its peer for a direct chat, its id for a group, null for Note to Self or a peerless row. */
        fun of(row: ConversationRow): TypingScope? = when (row.kind) {
            ConversationKind.Direct -> row.peerAci?.let(::Direct)
            ConversationKind.Group -> Group(row.id)
            ConversationKind.Self -> null
        }
    }
}

/**
 * The composer's side of typing indicators (MSGR-3.6-ANDROID): `started` on the first keystroke and then at most
 * once per [TYPING_SEND_INTERVAL_MS] while the text keeps changing; `stopped` on send or when the field empties — and
 * only after a `started` went out. Nothing at all is sent when typing_indicators is off, or for a muted, blocked or
 * request conversation. Runs on the injected [clock]; nothing here sleeps. [send] delivers one typing content to a
 * peer (in :app, through MessageSender off the main thread).
 *
 * Groups (MSGR-22.1-ANDROID): in a group conversation the same rules produce a typing document carrying the group's
 * id, handed to [sendGroup] — in :app the MSGR-6.2 group send path (GroupSender.send), never a 1:1 fan-out.
 *
 * A blocked conversation is [ConversationRow.blocked] (MSGR-5.6-ANDROID); the [blocked] parameters add a caller's own
 * knowledge of a block on top of it.
 */
class TypingSender(
    private val prefs: MessagingPrefs,
    private val clock: () -> Long,
    private val sendGroup: (groupId: String, content: Content.Typing) -> Unit = { _, _ -> },
    private val send: (peerAci: String, content: Content.Typing) -> Unit,
) {
    /** When the last `started` went out, per conversation id. */
    private val startedAt = HashMap<String, Long>()

    /** The composer text of [conversation] is now [text]. */
    @Synchronized
    fun onTextChanged(
        conversation: ConversationRow,
        text: String,
        blocked: Boolean = false,
    ) {
        val target = targetOf(conversation, blocked)
        if (target == null) {
            startedAt.remove(conversation.id)
            return
        }
        val now = clock()
        if (text.isEmpty()) {
            if (startedAt.remove(conversation.id) != null) deliver(target, TypingAction.Stopped, now)
            return
        }
        val last = startedAt[conversation.id]
        if (last == null || now - last >= TYPING_SEND_INTERVAL_MS) {
            startedAt[conversation.id] = now
            deliver(target, TypingAction.Started, now)
        }
    }

    /** The composer of [conversation] just sent its text. */
    @Synchronized
    fun onSent(
        conversation: ConversationRow,
        blocked: Boolean = false,
    ) {
        val wasTyping = startedAt.remove(conversation.id) != null
        val target = targetOf(conversation, blocked)
        if (wasTyping && target != null) deliver(target, TypingAction.Stopped, clock())
    }

    private fun deliver(
        target: TypingScope,
        action: TypingAction,
        now: Long,
    ) {
        when (target) {
            is TypingScope.Direct -> send(target.peerAci, Content.Typing(action, now))
            is TypingScope.Group -> sendGroup(target.groupId, Content.Typing(action, now, target.groupId))
        }
    }

    /** Who to tell, or null when typing must not be sent for [conversation] at all. */
    private fun targetOf(
        conversation: ConversationRow,
        blocked: Boolean,
    ): TypingScope? {
        val allowed =
            prefs.typingIndicators() &&
                !conversation.muted &&
                !conversation.request &&
                !conversation.blocked &&
                !blocked
        return if (allowed) TypingScope.of(conversation) else null
    }
}

/**
 * Who is typing where (MSGR-22.1-ANDROID; per peer since MSGR-3.6-ANDROID): ONE in-memory map, scope -> {aci ->
 * lastStartedAt}, shared by the chat list and the conversation screen. An entry clears on that aci's `stopped`
 * ([onReceived]), when a message from that aci lands in that conversation ([clear]), or [TYPING_CLEAR_MS] after its
 * last `started` on the injected [clock] — read lazily, so nothing here sleeps or runs a timer; [untilNextExpiry]
 * lets :app schedule the one re-read that makes an expiry visible. [onChange] runs after every change so :app can
 * re-render. Thread-safe: every access holds this object's lock; [onChange] runs after it is released.
 */
class TypingState(
    private val clock: () -> Long,
) {
    /** Per scope, who started typing when, in the order they first started (the group copy names them that way). */
    private val entries = HashMap<TypingScope, LinkedHashMap<String, Long>>()

    /** Called after every change, on the thread that made it. */
    @Volatile
    var onChange: () -> Unit = {}

    /** A typing content from [aci] in [scope] arrived; `started` counts from [at] (receipt time). */
    fun onReceived(
        scope: TypingScope,
        aci: String,
        action: TypingAction,
        at: Long = clock(),
    ) {
        synchronized(this) {
            prune(at)
            when (action) {
                TypingAction.Started -> entries.getOrPut(scope) { LinkedHashMap() }[aci] = at
                TypingAction.Stopped -> remove(scope, aci)
            }
        }
        onChange()
    }

    /** A 1:1 typing content from [peerAci] arrived: MSGR-3.6's form, filed under [TypingScope.Direct]. */
    fun onReceived(
        peerAci: String,
        action: TypingAction,
        at: Long = clock(),
    ) = onReceived(TypingScope.Direct(peerAci), peerAci, action, at)

    /** [aci] sent a message in [scope], which ends its typing there (and only there). */
    fun clear(
        scope: TypingScope,
        aci: String,
    ) {
        val removed = synchronized(this) { remove(scope, aci) }
        if (removed) onChange()
    }

    /** Who is typing in [scope] now, in the order they started; empty when no one (or every entry ran out). */
    @Synchronized
    fun typers(scope: TypingScope): List<String> {
        val now = clock()
        return entries[scope].orEmpty().filterValues { now - it < TYPING_CLEAR_MS }.keys.toList()
    }

    /** True while [aci]'s last `started` in [scope] is younger than [TYPING_CLEAR_MS]. */
    fun isTyping(
        scope: TypingScope,
        aci: String,
    ): Boolean = aci in typers(scope)

    /** True while [peerAci] is typing in its 1:1 conversation with this account. */
    fun isTyping(peerAci: String): Boolean = isTyping(TypingScope.Direct(peerAci), peerAci)

    /** Every scope someone is typing in now, with its typers in start order: the chat list's one read. */
    @Synchronized
    fun snapshot(): Map<TypingScope, List<String>> {
        val now = clock()
        return entries
            .mapValues { (_, typers) -> typers.filterValues { now - it < TYPING_CLEAR_MS }.keys.toList() }
            .filterValues { it.isNotEmpty() }
    }

    /**
     * Milliseconds on this state's own clock until the soonest live entry runs out (its `started` +
     * [TYPING_CLEAR_MS]), or null when no one is typing: the one wait :app needs to make an expiry visible.
     */
    @Synchronized
    fun untilNextExpiry(): Long? {
        val now = clock()
        return entries.values
            .flatMap { it.values }
            .map { it + TYPING_CLEAR_MS - now }
            .filter { it > 0 }
            .minOrNull()
    }

    /** Removes [aci] from [scope]; true when it was there. Caller holds the lock. */
    private fun remove(
        scope: TypingScope,
        aci: String,
    ): Boolean {
        val typers = entries[scope] ?: return false
        val removed = typers.remove(aci) != null
        if (typers.isEmpty()) entries.remove(scope)
        return removed
    }

    /** Drops entries that ran out by [now], so the map stays as small as who is typing. Caller holds the lock. */
    private fun prune(now: Long) {
        entries.values.forEach { typers -> typers.values.removeAll { now - it >= TYPING_CLEAR_MS } }
        entries.values.removeAll { it.isEmpty() }
    }
}
