package app.msgr.core.camera

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.AddCandidate
import app.msgr.core.groups.AddMembersRules

/**
 * One row of the review screen's Send to sheet (MSGR-31.19-ANDROID): My story, a chat, or a contact with no chat yet.
 * [key] is the row's identity in the selection, so one set of keys survives a search that hides the row.
 */
sealed interface SendTarget {
    val key: String

    /** My story: posted through the MSGR-23.8 story path to its own audience. */
    data object MyStory : SendTarget {
        override val key: String = "story"
    }

    /**
     * An existing conversation (direct, group or Note to Self); [ConversationRow]'s toString is its id only.
     * [memberCount] is a group's active roster size ("Group · N members"), null when not a group or not read.
     */
    data class Chat(
        val row: ConversationRow,
        val memberCount: Int? = null,
    ) : SendTarget {
        override val key: String = "chat:${row.id}"
    }

    /** A person from the address book's discovery with no direct chat yet; the chat is created at send. */
    data class Contact(
        val aci: String,
        val name: String,
        val username: String?,
    ) : SendTarget {
        override val key: String = "contact:$aci"

        /** The aci only: a name or username never reaches a log line. */
        override fun toString(): String = "Contact(aci=$aci)"
    }
}

/** The Send button's state: nothing picked (disabled), or "Send to N". */
sealed interface SendButton {
    /** No recipient: the button is disabled and reads "Choose who to send to". */
    data object Disabled : SendButton

    /** [count] recipients picked: the button is enabled and reads "Send to [count]". */
    data class SendTo(
        val count: Int,
    ) : SendButton
}

/** Which "Discard ...?" question closing an unsent capture asks. */
enum class DiscardPrompt { Photo, Video }

/** The note on the sheet's title row: the location line, or (View once on) why My story is off. */
enum class SheetNote { LocationRemoved, ViewOnceNoStories }

/**
 * What a Send fans out to: the story (or not), the chats and the contacts that still need a chat. [viewOnce]
 * (MSGR-31.20-ANDROID) makes every chat message a view-once photo; it is the ONE signal [CaptureSend] reads, and it can
 * never travel with the story (a view-once capture is never posted for 24 hours), so that pairing fails loudly here
 * instead of being trusted from whoever built the plan. [hd] (MSGR-31.7-ANDROID) is the original resolution for this
 * send — the ONE signal the metadata strip reads; it combines freely with [viewOnce] and with My story.
 */
data class CaptureSendPlan(
    val story: Boolean,
    val chats: List<ConversationRow>,
    val contacts: List<SendTarget.Contact>,
    val viewOnce: Boolean = false,
    val hd: Boolean = false,
) {
    init {
        require(!(viewOnce && story)) { "a view-once send never posts to My story" }
    }

    /** The number of recipients: what "Send to N" counts. */
    val count: Int get() = chats.size + contacts.size + if (story) 1 else 0
}

/**
 * The Send to sheet's rules (MSGR-31.19-ANDROID, design/msgr/CameraSend.dc.html), pure so every one is JVM-tested
 * and the Compose sheet only renders them. Who is offered reuses MSGR-28.3's share semantics (no blocked chat, no
 * unanswered request) and MSGR-6.4's contact candidates; the search is local — no transport parameter exists here, so
 * typing can never reach the network. Strings stay in :app; this returns values.
 */
object SendSheetRules {
    /**
     * Every row the sheet can offer, in order: My story, then the chats newest first by last message (a chat with no
     * message last, ties by id), then the [contacts] with no direct chat in [conversations] (one row per person, by
     * name). A contact is shown only while a search is typed ([visible]) but stays pickable once picked. A group chat
     * carries its active roster size from [groupSizes] (conversation id = group id), for its "Group · N members" line.
     */
    fun targets(
        conversations: List<ConversationRow>,
        contacts: List<AddCandidate>,
        selfAci: String,
        groupSizes: Map<String, Int> = emptyMap(),
    ): List<SendTarget> {
        val newestFirst = compareByDescending<ConversationRow> { it.lastMessageAt ?: Long.MIN_VALUE }.thenBy { it.id }
        val chats = conversations.filter { !it.blocked && !it.request }.sortedWith(newestFirst)
        val chatted = conversations.mapNotNull { it.peerAci }.toSet() + selfAci
        val others =
            contacts
                .filter { it.aci !in chatted }
                .distinctBy { it.aci }
                .sortedBy { it.name.lowercase() }
                .map { SendTarget.Contact(it.aci, it.name, it.username) }
        val chatRows =
            chats.map { row ->
                SendTarget.Chat(row, groupSizes[row.id].takeIf { row.kind == ConversationKind.Group })
            }
        return listOf(SendTarget.MyStory) + chatRows + others
    }

    /**
     * The rows shown for [query] (matched locally, ignoring case, against a chat's title and a contact's name or
     * username): My story always; a blank query shows every chat and no contact; a typed one filters both.
     */
    fun visible(
        all: List<SendTarget>,
        query: String,
    ): List<SendTarget> {
        val needle = query.trim()
        return all.filter { target ->
            when (target) {
                SendTarget.MyStory -> true
                is SendTarget.Chat -> needle.isEmpty() || ChatListFormat.displayTitle(target.row).contains(needle, true)
                is SendTarget.Contact ->
                    needle.isNotEmpty() &&
                        AddMembersRules.matches(AddCandidate(target.aci, target.name, target.username), needle)
            }
        }
    }

    /** The selection after a tap on [key]: added at the end, or removed. */
    fun toggle(
        selection: Set<String>,
        key: String,
    ): Set<String> = if (key in selection) LinkedHashSet(selection - key) else LinkedHashSet(selection + key)

    /** The Send button for [count] recipients. */
    fun sendButton(count: Int): SendButton = if (count <= 0) SendButton.Disabled else SendButton.SendTo(count)

    /** Which discard question a capture asks. */
    fun discardPrompt(isVideo: Boolean): DiscardPrompt = if (isVideo) DiscardPrompt.Video else DiscardPrompt.Photo

    /**
     * What [selection] means over [all]: keys that name no row (a stale pick) are dropped, order kept. With [viewOnce]
     * on, My story is not live even when it is picked (CameraSend.dc.html `live(k)`: the pick is kept but ignored), so
     * the plan never posts it and "Send to N" does not count it. [hd] is carried into the plan as it is.
     */
    fun plan(
        selection: Set<String>,
        all: List<SendTarget>,
        viewOnce: Boolean = false,
        hd: Boolean = false,
    ): CaptureSendPlan {
        val picked = all.filter { it.key in selection }
        return CaptureSendPlan(
            story = picked.any { it == SendTarget.MyStory && offered(it, viewOnce) },
            chats = picked.filterIsInstance<SendTarget.Chat>().map { it.row },
            contacts = picked.filterIsInstance<SendTarget.Contact>(),
            viewOnce = viewOnce,
            hd = hd,
        )
    }

    /**
     * The plan of a capture taken from inside one conversation (MSGR-31.21-ANDROID): that [row] only — never My story,
     * a contact or any other chat. The ONE rule for a conversation-entry send; [viewOnce] and [hd] are carried as they
     * are. `story` is fixed false, so [CaptureSendPlan]'s view-once-with-story refusal cannot fire here.
     */
    fun conversationPlan(
        row: ConversationRow,
        viewOnce: Boolean = false,
        hd: Boolean = false,
    ): CaptureSendPlan = CaptureSendPlan(
        story = false,
        chats = listOf(row),
        contacts = emptyList(),
        viewOnce = viewOnce,
        hd = hd,
    )

    /**
     * What a review starts with picked (MSGR-31.11-ANDROID): My story for the Stories entry, nothing otherwise. The ONE
     * rule; [plan] still drops a pick that names no row (Stories switched off offers no My story) and a view-once send
     * never counts it ([offered]).
     */
    fun preselected(destination: CameraDestination): Set<String> = if (destination is CameraDestination.Stories) {
        setOf(SendTarget.MyStory.key)
    } else {
        emptySet()
    }

    /** Whether [target] can be picked: with [viewOnce] on, My story cannot (a view-once photo is never a story). */
    fun offered(
        target: SendTarget,
        viewOnce: Boolean,
    ): Boolean = !(viewOnce && target == SendTarget.MyStory)

    /** The note beside the sheet's title: why My story is off while [viewOnce], else that location data is removed. */
    fun note(viewOnce: Boolean): SheetNote = if (viewOnce) SheetNote.ViewOnceNoStories else SheetNote.LocationRemoved
}
