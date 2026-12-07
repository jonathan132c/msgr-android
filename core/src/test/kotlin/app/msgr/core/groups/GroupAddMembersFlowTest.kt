package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.4-ANDROID AC6/AC7 over [FakeRelay] + [FakeGroupServer] with real libsignal stores: confirming "Add to group"
 * for Mara (one device) and Jonas (a phone and a linked tablet) sends exactly ONE PATCH /groups/{id} whose full roster
 * adds both as member at the revision on record, every new member DEVICE receives the group key 1:1 (and opens the
 * group with it), and the transcript gains exactly one "You added Mara and Jonas" row. A 403 (the permission changed
 * on the relay) writes nothing; a key-share failure after the PATCH still records the roster change.
 */
class GroupAddMembersFlowTest {
    private val clock = { T0 }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val mara = GroupParty(MARA, relay, clock)
    private val jonas = GroupParty(JONAS, relay, clock)

    // Jonas's linked tablet: the same account and identity key, its own registration and pre-keys.
    private val jonasTablet =
        GroupParty(JONAS, relay, clock, deviceId = 2, identity = jonas.party.protocol.identityKeyPair)
    private val names = mapOf(MARA to "Mara", JONAS to "Jonas")

    private fun createGroup(): String {
        val created = a.manager.create("Tenants Union", "", listOf(B))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        b.pump()
        return (created as GroupOutcome.Created).groupId
    }

    private fun patches(groupId: String): List<PatchGroupRequest> = relay.calls
        .filter { it.method == HttpMethod.PATCH && it.path == "/groups/$groupId" }
        .map { GroupsJson.decodeFromString<PatchGroupRequest>(checkNotNull(it.request.jsonBody)) }

    private fun membersAddedRows(
        party: GroupParty,
        groupId: String,
    ): List<MessageRow> = party.party.messages.messages(groupId).filter { it.kind == MessageKind.MembersAdded }

    @Test
    fun `confirming sends one PATCH adding both as member, keys reach every new device, one You added row`() {
        val groupId = createGroup()
        val revision = checkNotNull(a.groups.group(groupId)).revision
        val before = patches(groupId).size

        val outcome = a.manager.addMembers(groupId, listOf(MARA, JONAS), names)

        assertTrue(outcome is GroupOutcome.Patched, "addMembers answered $outcome")
        val sent = patches(groupId).drop(before)
        assertEquals(1, sent.size, "PATCH /groups/$groupId requests: ${sent.size}")
        assertEquals(revision, sent.single().revision, "the revision the PATCH carried")
        val roster = checkNotNull(sent.single().members).associate { it.aci to it.role }
        assertEquals(mapOf(A to "admin", B to "member", MARA to "member", JONAS to "member"), roster, "the roster sent")
        assertEquals(setOf(A, B, MARA, JONAS), server.groups.getValue(groupId).members.keys, "the relay's roster")

        val key = checkNotNull(a.groups.group(groupId)?.key)
        listOf(mara, jonas, jonasTablet).forEach { device ->
            val label = "${device.aci}.${device.party.deviceId}"
            val results = device.pump()
            assertTrue(results.isNotEmpty() && results.all { it == ReceiveResult.GroupUpdated }, "$label got $results")
            assertArrayEquals(key, device.groups.group(groupId)?.key, "$label's group key")
            assertEquals("Tenants Union", device.groups.group(groupId)?.state?.name, "$label opened the group state")
        }

        val rows = membersAddedRows(a, groupId)
        assertEquals(1, rows.size, "members-added rows: ${rows.size}")
        assertEquals(listOf("Mara", "Jonas"), AddMembersRules.namesOf(rows.single().body), "the row's names")
        assertEquals("Mara and Jonas", AddMembersRules.joinNames(AddMembersRules.namesOf(rows.single().body)), "joined")
        assertEquals(A, rows.single().senderAci, "the row is this account's")
        val conversation = checkNotNull(a.party.messages.conversation(groupId))
        assertEquals(0, conversation.unreadCount, "the row counted as unread")
    }

    @Test
    fun `each new member device gets exactly one groupKey content 1 to 1`() {
        val groupId = createGroup()
        val keysTo = mutableListOf<String>()
        val counting =
            ContentSender { peer, content, timestamp ->
                if (content is Content.GroupKey) keysTo += peer
                a.party.sender.send(peer, content, timestamp)
            }
        val sender = GroupSender(a.party.protocol, a.groups, a.client, counting, A, ownSessions = a.party.sender)
        val manager = GroupManager(a.groups, a.party.messages, a.client, sender, counting, A, clock)

        val outcome = manager.addMembers(groupId, listOf(MARA, JONAS), names)

        assertTrue(outcome is GroupOutcome.Patched, "addMembers answered $outcome")
        assertEquals(listOf(MARA, JONAS), keysTo.sorted(), "groupKey sends (one per account, fanned out per device)")
        val toJonas = relay.calls.count { it.method == HttpMethod.PUT && it.path == "/messages/$JONAS" }
        assertTrue(toJonas >= 1, "no 1:1 PUT /messages/$JONAS")
        val tabletKeys = jonasTablet.pump().count { it == ReceiveResult.GroupUpdated }
        assertTrue(tabletKeys >= 1, "Jonas's tablet received no group content")
        assertArrayEquals(a.groups.group(groupId)?.key, jonasTablet.groups.group(groupId)?.key, "the tablet's key")
    }

    @Test
    fun `a 403 from the relay is NotAllowed, writes no row and leaves the roster unchanged`() {
        val groupId = createGroup()
        // A member (B) whose view still says addMembers = members, after an admin made it admins-only on the relay.
        assertTrue(b.manager.refresh(groupId) != null, "B's view of the group")
        server.groups.getValue(groupId).permissions =
            GroupPermissions(addMembers = PermissionLevel.Admins).toWire()

        val outcome = b.manager.addMembers(groupId, listOf(MARA, JONAS), names)

        assertEquals(GroupFailure.NotAllowed, outcome, "B's addMembers after the permission changed")
        assertEquals(setOf(A, B), server.groups.getValue(groupId).members.keys, "the relay's roster")
        assertTrue(membersAddedRows(b, groupId).isEmpty(), "a refused add wrote a members-added row")
        assertTrue(relay.pending(MARA, 1).isEmpty(), "Mara was sent ${relay.pending(MARA, 1).size} envelopes")
    }

    @Test
    fun `a key share that fails after the PATCH still writes the row and returns the share failure`() {
        val groupId = createGroup()
        val refusing =
            ContentSender { peer, content, timestamp ->
                if (peer == JONAS) SendResult.Blocked else a.party.sender.send(peer, content, timestamp)
            }
        val sender = GroupSender(a.party.protocol, a.groups, a.client, refusing, A, ownSessions = a.party.sender)
        val manager = GroupManager(a.groups, a.party.messages, a.client, sender, refusing, A, clock)

        val outcome = manager.addMembers(groupId, listOf(MARA, JONAS), names)

        assertTrue(outcome is GroupFailure.Undelivered, "addMembers with Jonas unreachable answered $outcome")
        assertEquals(setOf(A, B, MARA, JONAS), server.groups.getValue(groupId).members.keys, "the relay's roster")
        assertEquals(1, patches(groupId).size, "PATCH requests")
        val rows = membersAddedRows(a, groupId)
        assertEquals(listOf(listOf("Mara", "Jonas")), rows.map { AddMembersRules.namesOf(it.body) }, "rows written")
    }

    @Test
    fun `adding only people already on the roster sends nothing and writes no row`() {
        val groupId = createGroup()
        val before = relay.calls.size

        val outcome = a.manager.addMembers(groupId, listOf(B), mapOf(B to "Bea"))

        assertEquals(GroupOutcome.Done, outcome, "an add with nobody new")
        assertEquals(before, relay.calls.size, "requests: ${relay.calls.size - before}")
        assertTrue(membersAddedRows(a, groupId).isEmpty(), "a no-op add wrote a row")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val MARA = "0d000000-0000-4000-8000-00000000000d"
        const val JONAS = "0e000000-0000-4000-8000-00000000000e"
    }
}
