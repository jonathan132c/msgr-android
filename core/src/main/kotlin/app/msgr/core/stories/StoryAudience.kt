package app.msgr.core.stories

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupStatus

/** Who a story goes to (MSGR-23.8-ANDROID): the "Send to" card's three kinds of row. */
sealed interface Audience {
    /** Everyone with an accepted, unblocked direct chat. */
    data object MyStory : Audience

    /** The accounts of custom list [id] that are still reachable. */
    data class CustomList(
        val id: String,
    ) : Audience

    /** Group [id]: one group send, never a 1:1 fan-out. */
    data class Group(
        val id: String,
    ) : Audience
}

/** One row of the "Send to" card: [audience], its display [title] (null for My story) and its people [count]. */
data class SendToRow(
    val audience: Audience,
    val title: String?,
    val count: Int,
)

/**
 * The story audience rules (MSGR-23.8-ANDROID). Recipients are RE-DERIVED at send time from the conversations and
 * the group records — never trusted from a cached list — so a person blocked after a custom list was saved, or a
 * request that has not been accepted, never receives a story.
 */
object StoryAudience {
    /**
     * The accounts a 1:1 fan-out of [audience] reaches, from the conversations as they are NOW: a Direct chat that is
     * not a request, not blocked and not this account. My story is every such chat; a custom list is its acis less
     * any whose direct row is now blocked or a request and less [selfAci] (an aci with no direct row is kept, as
     * before any chat there is nothing to be blocked). A group audience has no 1:1 recipients (empty).
     */
    fun directPeers(
        audience: Audience,
        selfAci: String,
        conversations: List<ConversationRow>,
        list: StoryList?,
    ): List<String> {
        val direct = conversations.filter { it.kind == ConversationKind.Direct }
        val refused = direct.filter { it.request || it.blocked }.mapNotNull { it.peerAci }.toSet()
        return when (audience) {
            Audience.MyStory ->
                direct
                    .filter { !it.request && !it.blocked }
                    .mapNotNull { it.peerAci }
                    .filter { it != selfAci }
                    .distinct()
            is Audience.CustomList ->
                list?.acis.orEmpty().filter { it != selfAci && it !in refused }.distinct()
            is Audience.Group -> emptyList()
        }
    }

    /** True when this account may post to [record] now: it is active and sendMessages admits its role. */
    fun canPostToGroup(
        record: GroupRecord,
        selfAci: String,
    ): Boolean = record.status == GroupStatus.Active &&
        record.permissions.allows(GroupPermission.SendMessages, record.roleOf(selfAci))

    /**
     * The "Send to" card's rows: My story first (the default), then one per custom list (its stored people), then one
     * per group this account can post to (its active roster), titled by the group's name or its conversation's.
     */
    fun rows(
        lists: List<StoryList>,
        groups: List<GroupRecord>,
        conversations: List<ConversationRow>,
        selfAci: String,
    ): List<SendToRow> {
        val titles = conversations.filter { it.kind == ConversationKind.Group }.associate { it.id to it.title }
        val custom = lists.map { SendToRow(Audience.CustomList(it.id), it.name, it.acis.size) }
        val grouped =
            groups.filter { canPostToGroup(it, selfAci) }.mapNotNull { record ->
                val named = record.state?.name?.takeIf { it.isNotBlank() }
                val title = named ?: titles[record.id]?.takeIf { it.isNotBlank() }
                title?.let { SendToRow(Audience.Group(record.id), it, record.activeMembers.size) }
            }
        return listOf(SendToRow(Audience.MyStory, null, 0)) + custom + grouped
    }
}
