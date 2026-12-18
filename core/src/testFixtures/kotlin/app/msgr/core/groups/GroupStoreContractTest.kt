package app.msgr.core.groups

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.messaging.MessageRow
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
        // MSGR-33.9-ANDROID: the relay's screenshot flag survives a write and a read (migration 0024's column).
        blockScreenshotters = true,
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

    private fun row(
        id: String,
        conversationId: String,
        sender: String,
        sentAt: Long,
    ) = MessageRow(id, conversationId, sender, sentAt, receivedAt = sentAt, body = "b-$id")

    /**
     * MSGR-33.13-ANDROID: a wipe deletes the group record (key + roster), its recorded distribution ids and pending
     * disband, its conversation and every row in it — messages, reactions, pins, edits — and writes no system row; a
     * 1:1 conversation and its rows are untouched; a second wipe is a no-op answering null.
     */
    @Test
    open fun wipeDeletesTheGroupAndEveryRowOnce() {
        val stores = newStores()
        stores.groups.putGroup(full())
        stores.groups.groupConversation(GROUP, "Tenants Union", 0, T0)
        stores.groups.recordDistribution(GROUP, MEMBER, 1, UUID.fromString(DISTRIBUTION))
        stores.groups.markDisbandPending(GROUP)
        listOf(row("g1", GROUP, MEMBER, T0 + 1), row("g2", GROUP, ADMIN, T0 + 2)).forEach {
            check(stores.messages.insertMessage(it, incoming = it.senderAci != ADMIN)) { "insert ${it.id}" }
        }
        stores.messages.putReaction("g1", ADMIN, "👍")
        stores.messages.putPin(GROUP, "g2", T0 + 3)
        check(stores.messages.applyEdit("g2", "edited", T0 + 4)) { "edit g2" }
        val direct = stores.messages.directConversation(MEMBER, T0)
        check(stores.messages.insertMessage(row("d1", direct.id, MEMBER, T0 + 5), incoming = true)) { "insert d1" }

        val wiped = stores.groups.wipeGroup(GROUP)

        check(wiped?.conversationId == GROUP) { "wipe answered $wiped" }
        check(wiped.messageIds.sorted() == listOf("g1", "g2")) { "wiped message ids ${wiped.messageIds}" }
        check(stores.groups.group(GROUP) == null) { "group record after the wipe ${stores.groups.group(GROUP)}" }
        check(stores.groups.groups().isEmpty()) { "groups after the wipe ${stores.groups.groups()}" }
        val conversation = stores.messages.conversation(GROUP)
        check(conversation == null) { "group conversation $conversation" }
        val left = stores.messages.messages(GROUP)
        check(left.isEmpty()) { "group rows, system rows included: $left" }
        check(stores.messages.reactions(listOf("g1", "g2")).values.all { it.isEmpty() }) { "reactions left" }
        check(stores.messages.pins(GROUP).isEmpty()) { "pins ${stores.messages.pins(GROUP)}" }
        check(stores.messages.edits("g2").isEmpty()) { "edits ${stores.messages.edits("g2")}" }
        check(stores.groups.disbandsPending().isEmpty()) { "pending ${stores.groups.disbandsPending()}" }
        check(stores.messages.messages(direct.id).map { it.id } == listOf("d1")) { "the 1:1 conversation's rows" }
        check(stores.messages.conversation(direct.id) != null) { "the 1:1 conversation went with the group" }
        check(stores.groups.wipeGroup(GROUP) == null) { "a second wipe answered something" }
    }

    /** MSGR-33.13-ANDROID: an unconfirmed groupDisband is remembered until answered, then forgotten. */
    @Test
    open fun pendingDisbandsAreRememberedUntilCleared() {
        val stores = newStores()

        stores.groups.markDisbandPending(GROUP)
        stores.groups.markDisbandPending(GROUP)
        stores.groups.markDisbandPending(OTHER_GROUP)

        check(stores.groups.disbandsPending().sorted() == listOf(GROUP, OTHER_GROUP).sorted()) {
            "pending ${stores.groups.disbandsPending()}"
        }
        stores.groups.clearDisbandPending(GROUP)
        val afterClear = stores.groups.disbandsPending()
        check(afterClear == listOf(OTHER_GROUP)) { "after clear $afterClear" }
        check(stores.groups.wipeGroup(OTHER_GROUP) == null) { "a wipe of a group never held answered something" }
        check(stores.groups.disbandsPending().isEmpty()) { "a wipe left its pending mark" }
    }

    /** Ids shared with the :app subclass. */
    companion object {
        const val OTHER_GROUP = "6f2c9b4d-1e3a-4c7b-8d8f-2a3b4c5d6e7f"
        const val DISTRIBUTION = "22222222-3333-4444-8555-666666666666"
        const val GROUP = "5e1b8a3c-0d2f-4b6a-9c7e-1f2a3b4c5d6e"
        const val ADMIN = "0a000000-0000-4000-8000-00000000000a"
        const val MEMBER = "0b000000-0000-4000-8000-00000000000b"
        const val PENDING = "0e000000-0000-4000-8000-00000000000e"
        const val T0 = 1_700_000_000_000L
    }
}
