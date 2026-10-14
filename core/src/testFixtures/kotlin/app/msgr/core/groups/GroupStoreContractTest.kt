package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.messaging.MessageStore
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * The group-store CONTRACT (MSGR-6.2-ANDROID): what any [GroupStore] must keep for the group rules to hold. :core runs
 * it against [InMemoryGroupStore]; :app's androidTest runs the SAME methods against GroupDao over SQLCipher from a
 * JUnit 4 subclass that re-annotates each override — shaped like MessageStoreContractTest: `open` camelCase methods
 * and plain `check`s carrying the actual values. A JUnit 4 subclass must re-annotate every NEW method here.
 */
abstract class GroupStoreContractTest {
    /** A group store and the message store its conversations land in. */
    class Stores(
        val groups: GroupStore,
        val messages: MessageStore,
    )

    /** Fresh, empty stores. */
    protected abstract fun newStores(): Stores

    private fun full(): GroupRecord = GroupRecord(
        id = GROUP,
        revision = 7,
        members =
        listOf(
            GroupMember(ADMIN, GroupRole.Admin),
            GroupMember(MEMBER, GroupRole.Member),
            GroupMember(PENDING, GroupRole.Pending),
        ),
        permissions =
        GroupPermissions(
            addMembers = PermissionLevel.Admins,
            sendMessages = PermissionLevel.Admins,
            editInfo = PermissionLevel.Members,
            pinMessages = PermissionLevel.Members,
        ),
        state = GroupState("Tenants Union", "Building updates and meeting notes", "att-1", 604_800),
        inviteLinkApproval = true,
        key = ByteArray(GroupStateCipher.KEY_BYTES) { it.toByte() },
        distributionId = UUID.fromString("11111111-2222-4333-8444-555555555555"),
        status = GroupStatus.Active,
        senderKeySentTo = setOf(MEMBER, ADMIN),
        inviteLinkId = "0123456789abcdef0123456789abcdef",
    )

    @Test
    open fun everyFieldRoundTrips() {
        val stores = newStores()
        val record = full()

        stores.groups.putGroup(record)

        val read = stores.groups.group(GROUP)
        check(read == record) { "read back $read, wrote $record" }
        check(read?.members?.map { it.aci } == record.members.map { it.aci }) { "roster order ${read?.members}" }
        check(stores.groups.groups().map { it.id } == listOf(GROUP)) { "groups ${stores.groups.groups()}" }
    }

    @Test
    open fun aRecordWithoutStateOrKeyRoundTrips() {
        val stores = newStores()
        val pending =
            GroupRecord(GROUP, 3, listOf(GroupMember(MEMBER, GroupRole.Pending)), status = GroupStatus.PendingApproval)

        stores.groups.putGroup(pending)

        val read = stores.groups.group(GROUP)
        check(read == pending) { "read back $read" }
        check(read?.state == null && read.key == null) { "state ${read?.state}, key present ${read?.key != null}" }
        check(read?.distributionId == GroupDistribution.initialId(GROUP)) { "distribution ${read?.distributionId}" }
    }

    @Test
    open fun putReplacesTheRosterWhole() {
        val stores = newStores()
        stores.groups.putGroup(full())

        val smaller = full().copy(revision = 8, members = listOf(GroupMember(ADMIN, GroupRole.Admin)))
        stores.groups.putGroup(smaller)

        val read = stores.groups.group(GROUP)
        check(read?.members == smaller.members) { "roster ${read?.members}" }
        check(read?.revision == 8) { "revision ${read?.revision}" }
        check(stores.groups.group("unknown") == null) { "an unknown group read as a record" }
    }

    @Test
    open fun groupConversationIsCreatedOnceAndRetitled() {
        val stores = newStores()

        val first = stores.groups.groupConversation(GROUP, GroupRecord.UNTITLED, 0, T0)
        val second = stores.groups.groupConversation(GROUP, "Tenants Union", 604_800, T0 + 1)

        check(first.id == GROUP && second.id == GROUP) { "conversation ids ${first.id}, ${second.id}" }
        val stored = stores.messages.conversation(GROUP)
        check(stored?.kind == ConversationKind.Group) { "kind ${stored?.kind}" }
        check(stored?.title == "Tenants Union") { "title ${stored?.title}" }
        check(stored?.expireTimerSeconds == 604_800) { "timer ${stored?.expireTimerSeconds}" }
        check(stored?.peerAci == null) { "a group conversation has peer ${stored?.peerAci}" }
    }

    /** Ids shared with the :app subclass. */
    companion object {
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val ADMIN = "0a000000-0000-4000-8000-00000000000a"
        const val MEMBER = "0b000000-0000-4000-8000-00000000000b"
        const val PENDING = "0e000000-0000-4000-8000-00000000000e"
        const val T0 = 1_700_000_000_000L
    }
}
