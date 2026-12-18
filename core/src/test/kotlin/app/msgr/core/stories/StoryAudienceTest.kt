package app.msgr.core.stories

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupPermissions
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStatus
import app.msgr.core.groups.PermissionLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-23.8-ANDROID AC4's rule half: the audience is re-derived at SEND time, so a person blocked after a custom list
 * was saved, a message request and this account itself never receive a story.
 */
class StoryAudienceTest {
    private fun direct(
        aci: String,
        request: Boolean = false,
        blocked: Boolean = false,
    ) = ConversationRow(id = "c-$aci", peerAci = aci, request = request, blocked = blocked)

    private val chats =
        listOf(
            direct(MARA),
            direct(JONAS),
            direct(DAD),
            direct(BLOCKED, blocked = true),
            direct(REQUEST, request = true),
            direct(ME),
            ConversationRow(id = GROUP, kind = ConversationKind.Group, title = "Tenants Union"),
        )

    @Test
    fun `my story is every accepted unblocked direct chat, never a request, a blocked chat, a group or this account`() {
        val peers = StoryAudience.directPeers(Audience.MyStory, ME, chats, null)

        assertEquals(listOf(MARA, JONAS, DAD), peers, "My story recipients")
    }

    @Test
    fun `a custom list drops an aci whose direct chat is now blocked or a request, and this account`() {
        val list = StoryList("l", "Close friends", listOf(MARA, BLOCKED, REQUEST, ME, JONAS))

        val peers = StoryAudience.directPeers(Audience.CustomList("l"), ME, chats, list)

        assertEquals(listOf(MARA, JONAS), peers, "custom list recipients after the send-time re-derivation")
    }

    @Test
    fun `a custom list keeps an aci that has no direct chat yet`() {
        val list = StoryList("l", "x", listOf(STRANGER))

        val peers = StoryAudience.directPeers(Audience.CustomList("l"), ME, chats, list)

        assertEquals(listOf(STRANGER), peers, "a stranger's aci")
    }

    @Test
    fun `a group has no one to one recipients`() {
        assertEquals(emptyList<String>(), StoryAudience.directPeers(Audience.Group(GROUP), ME, chats, null))
    }

    @Test
    fun `a group can be posted to only while active and with sendMessages open to this role`() {
        val members = listOf(GroupMember(ME, GroupRole.Member), GroupMember(MARA, GroupRole.Admin))
        val open = GroupRecord(GROUP, 1, members, state = GroupState("Tenants Union"))
        val adminsOnly = open.copy(permissions = GroupPermissions(sendMessages = PermissionLevel.Admins))

        assertEquals(true, StoryAudience.canPostToGroup(open, ME), "an active member of an open group")
        assertEquals(false, StoryAudience.canPostToGroup(adminsOnly, ME), "a member of an admins-only group")
        assertEquals(false, StoryAudience.canPostToGroup(open.copy(status = GroupStatus.Left), ME), "a left group")
        val pending = open.copy(status = GroupStatus.PendingApproval)
        assertEquals(false, StoryAudience.canPostToGroup(pending, ME), "a pending group")
    }

    @Test
    fun `the Send to card lists My story first, then each custom list, then each group this account can post to`() {
        val members =
            listOf(
                GroupMember(ME, GroupRole.Member),
                GroupMember(MARA, GroupRole.Admin),
                GroupMember(DAD, GroupRole.Member),
            )
        val group = GroupRecord(GROUP, 1, members, state = GroupState("Tenants Union"))
        val left = GroupRecord("g-left", 1, members, state = GroupState("Old"), status = GroupStatus.Left)
        val lists = listOf(StoryList("l", "Close friends", listOf(MARA, JONAS)))

        val rows = StoryAudience.rows(lists, listOf(group, left), chats, ME)

        assertEquals(
            listOf(
                SendToRow(Audience.MyStory, null, 0),
                SendToRow(Audience.CustomList("l"), "Close friends", 2),
                SendToRow(Audience.Group(GROUP), "Tenants Union", 3),
            ),
            rows,
            "the card's rows",
        )
    }

    private companion object {
        const val ME = "0a000000-0000-4000-8000-00000000000a"
        const val MARA = "0b000000-0000-4000-8000-00000000000b"
        const val JONAS = "0c000000-0000-4000-8000-00000000000c"
        const val DAD = "0d000000-0000-4000-8000-00000000000d"
        const val BLOCKED = "0e000000-0000-4000-8000-00000000000e"
        const val REQUEST = "0f000000-0000-4000-8000-00000000000f"
        const val STRANGER = "10000000-0000-4000-8000-000000000010"
        const val GROUP = "0a1a2b3c-0000-4000-8000-0000000000aa"
    }
}
