package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.registration.HttpMethod
import app.msgr.core.screenshots.ScreenshotPrivacy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-33.9-ANDROID over [FakeRelay] + [FakeGroupServer]: the group's plaintext `blockScreenshotters` flag. AC7: a
 * fetch where it goes false -> true inserts "Screenshot blocking is now required in this group" ONCE, a second fetch
 * with the same value none, the admin who changed it sees its own "You required …" row instead. AC3's core half: a
 * member is refused before any request, and a relay 403 (whatever editInfo says) is NotAllowed with nothing saved.
 */
class GroupScreenshotFlagTest {
    private var now = 1_800_000_000_000L
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val admin = GroupParty(ADMIN, relay, clock)
    private val member = GroupParty(MEMBER, relay, clock)

    private fun createGroup(): String {
        val created = admin.manager.create("Tenants Union", "", listOf(MEMBER))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        member.pump()
        return (created as GroupOutcome.Created).groupId
    }

    private fun policyRows(
        party: GroupParty,
        groupId: String,
    ): List<MessageRow> = party.party.messages.messages(groupId).filter { it.kind == MessageKind.GroupScreenshotPolicy }

    private fun sentences(
        party: GroupParty,
        groupId: String,
    ) = policyRows(party, groupId).map {
        // A null name reads as this account's own row; the member's system row is sent by the group, never an account.
        val own = if (it.senderAci == party.aci) null else "the group"
        ScreenshotPrivacy.sentence(it.kind, ScreenshotPrivacy.requiredOf(it.body), own)
    }

    private fun patches(groupId: String): List<FakeRelay.Call> {
        val path = "/groups/$groupId"
        return relay.calls.filter { it.method == HttpMethod.PATCH && it.path == path }
    }

    @Test
    fun `a fetch where the flag goes false to true inserts the row once, and a second fetch none`() {
        val groupId = createGroup()
        assertEquals(emptyList<MessageRow>(), policyRows(member, groupId), "rows before any change")
        assertTrue(admin.manager.setBlockScreenshotters(groupId, true) is GroupOutcome.Patched, "the admin's PATCH")
        now += 1_000

        member.manager.refresh(groupId)
        assertEquals(
            listOf("Screenshot blocking is now required in this group"),
            sentences(member, groupId),
            "rows after the first fetch",
        )
        now += 1_000
        member.manager.refresh(groupId)

        assertEquals(1, policyRows(member, groupId).size, "a second fetch with the same value inserted another row")
        assertTrue(checkNotNull(member.groups.group(groupId)).blockScreenshotters, "the flag was not saved")
    }

    @Test
    fun `turning it off inserts the no-longer row, and the admin sees only its own You rows`() {
        val groupId = createGroup()
        admin.manager.setBlockScreenshotters(groupId, true)
        now += 1_000
        member.manager.refresh(groupId)
        now += 1_000
        admin.manager.setBlockScreenshotters(groupId, false)
        now += 1_000

        member.manager.refresh(groupId)
        admin.manager.refresh(groupId)

        assertEquals(
            listOf(
                "Screenshot blocking is now required in this group",
                "Screenshot blocking is no longer required in this group",
            ),
            sentences(member, groupId),
            "the member's rows",
        )
        assertEquals(
            listOf("You required screenshot blocking", "You stopped requiring screenshot blocking"),
            sentences(admin, groupId),
            "the admin's rows (its own refresh added none)",
        )
    }

    @Test
    fun `a member who joins a group that already requires blocking gets no row for the first adopt`() {
        val groupId = createGroup()
        admin.manager.setBlockScreenshotters(groupId, true)
        val newcomer = GroupParty(NEWCOMER, relay, clock)

        admin.manager.addMembers(groupId, listOf(NEWCOMER))
        newcomer.pump()

        val record = checkNotNull(newcomer.groups.group(groupId)) { "the newcomer never adopted the group" }
        assertTrue(record.blockScreenshotters, "the newcomer did not learn the flag")
        assertEquals(emptyList<MessageRow>(), policyRows(newcomer, groupId), "a first adopt wrote a row")
    }

    @Test
    fun `a member is refused before any request and a relay 403 is NotAllowed with nothing saved`() {
        val groupId = createGroup()
        val before = patches(groupId).size

        val refused = member.manager.setBlockScreenshotters(groupId, true)

        assertEquals(GroupFailure.NotAllowed, refused, "a member's toggle")
        assertEquals(before, patches(groupId).size, "a member's toggle reached the relay")

        val revision = checkNotNull(admin.groups.group(groupId)).revision
        server.scriptPatch({ FakeGroupServer.FORBIDDEN })
        val forbidden = admin.manager.setBlockScreenshotters(groupId, true)

        assertEquals(GroupFailure.NotAllowed, forbidden, "the relay's 403")
        val saved = checkNotNull(admin.groups.group(groupId))
        assertFalse(saved.blockScreenshotters, "a refused change was saved")
        assertEquals(revision, saved.revision, "a refused change moved the revision")
        assertEquals(emptyList<MessageRow>(), policyRows(admin, groupId), "a refused change wrote a row")
    }

    @Test
    fun `the relay refuses a member's flag change whatever editInfo says`() {
        val groupId = createGroup()
        admin.manager.setPermission(groupId, GroupPermission.EditInfo, PermissionLevel.Members)
        member.manager.refresh(groupId)
        val revision = checkNotNull(member.groups.group(groupId)).revision

        val outcome = member.client.patch(groupId, revision, GroupChange(blockScreenshotters = true))

        assertEquals(GroupFailure.NotAllowed, outcome, "a member's PATCH with editInfo open to members")
        assertFalse(server.groups.getValue(groupId).blockScreenshotters, "the relay accepted a member's flag")
        assertNotNull(server.groups[groupId], "the group vanished")
    }

    private companion object {
        const val ADMIN = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val MEMBER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val NEWCOMER = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
    }
}
