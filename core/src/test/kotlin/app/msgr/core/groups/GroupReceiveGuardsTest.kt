package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-6.2-ANDROID review round 1: what a group receiver must refuse. A blocked sender's group messages are dropped
 * before decryption, as its 1:1 ones are (MSGR-5.6), and a group key is never stored without being checked against a
 * fetched snapshot — neither when GET /groups/{id} fails, nor when the key does not open the relay's state.
 */
class GroupReceiveGuardsTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val groupId = (created as GroupOutcome.Created).groupId
        assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), b.pump(), "B's keys")
        return groupId
    }

    @Test
    fun `a blocked member's group message is dropped before decryption and nothing is stored`() {
        val groupId = createGroup()
        b.party.messages.setBlocked(A, blocked = true, now = now)

        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "still here"), "A's send")

        assertEquals(listOf(ReceiveResult.Blocked), b.pump(), "B's handling of a blocked member's group message")
        assertTrue(b.party.messages.messages(groupId).isEmpty(), "B stored a blocked member's group message")
        assertEquals(0, b.party.messages.conversation(groupId)?.unreadCount ?: 0, "B's unread count")
    }

    @Test
    fun `a group key from a 1 to 1 sender is not stored when GET groups id fails`() {
        val groupId = createGroup()
        val onRecord = checkNotNull(b.groups.group(groupId)?.key) { "B holds no group key" }
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.GET && request.path == "/groups/$groupId") {
                HttpResponse(503, """{"error":{"code":"UNAVAILABLE"}}""")
            } else {
                routes?.invoke(caller, device, request)
            }
        }
        val outsider = GroupParty(D, relay, clock)
        val injected = ByteArray(32) { 0x42 }
        val revision = checkNotNull(b.groups.group(groupId)).revision + 1
        outsider.party.sender.send(B, Content.GroupKey(groupId, injected, revision), now)

        assertEquals(listOf(ReceiveResult.Ignored), b.pump(), "B's handling of an unverifiable group key")
        assertArrayEquals(onRecord, b.groups.group(groupId)?.key, "B adopted a key the relay never confirmed")
    }

    @Test
    fun `adopt keeps the key on record when the offered key does not open the relay's state`() {
        val groupId = createGroup()
        val onRecord = checkNotNull(b.groups.group(groupId)?.key) { "B holds no group key" }
        val snapshot = (b.client.fetch(groupId) as? GroupOutcome.Fetched)?.snapshot
        assertNotNull(snapshot, "GET /groups/$groupId")

        val adopted = b.manager.adopt(checkNotNull(snapshot), ByteArray(32) { 0x42 })

        assertArrayEquals(onRecord, adopted.key, "adopt stored a key that does not open the state")
        assertArrayEquals(onRecord, b.groups.group(groupId)?.key, "the stored key")
        assertEquals(NAME, adopted.state?.name, "the state B holds")
        assertTrue(server.groups.containsKey(groupId), "the relay's group")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val NAME = "Tenants Union"
    }
}
