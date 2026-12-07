package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Committed creation and key fanout recover without starving later members or minting a second group. */
class GroupDistributionRecoveryTest {
    @Test
    fun `creation survives a blocked member and send retries only their keys`() = recover(false)

    @Test
    fun `a failed sender key leaves that peer pending without starving later peers`() = recover(true)

    private fun recover(failOnSenderKey: Boolean) {
        val relay = FakeRelay()
        val server = FakeGroupServer(relay)
        val clock = { 1_700_000_000_000L }
        val a = GroupParty(A, relay, clock)
        val b = GroupParty(B, relay, clock)
        val c = GroupParty(C, relay, clock)
        var blocked = true
        val keyAttempts = mutableListOf<String>()
        val transport = ContentSender { peer, content, timestamp ->
            if (content is Content.GroupKey) keyAttempts += peer
            val refuse = peer == B && blocked && (!failOnSenderKey || content is Content.SenderKeyDistribution)
            if (refuse) SendResult.Blocked else a.party.sender.send(peer, content, timestamp)
        }
        val sender = GroupSender(a.party.protocol, a.groups, a.client, transport, A, ownSessions = a.party.sender)
        val manager = GroupManager(a.groups, a.party.messages, a.client, sender, transport, A, clock)

        val outcome = manager.create("Recovery", "", listOf(B, C))

        assertTrue(outcome is GroupOutcome.Created, "committed creation returned $outcome")
        val id = (outcome as GroupOutcome.Created).groupId
        assertEquals(setOf(C), a.groups.group(id)?.senderKeySentTo, "only C received both keys")
        assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), c.pump(), "C was starved")
        assertTrue(manager.send(id, "pending") is GroupFailure.Undelivered, "atomic roster send must fail honestly")
        assertTrue(server.batches(id).isEmpty(), "a partial roster batch was submitted")

        blocked = false
        assertEquals(GroupOutcome.Done, manager.send(id, "recovered"), "retry did not recover the pending member")
        assertEquals(setOf(B, C), a.groups.group(id)?.senderKeySentTo, "confirmed peers were not persisted")
        assertEquals(listOf(B, C, B, B), keyAttempts, "successful C must not receive redundant key retries")
        assertEquals(1, server.createdStates().size, "retry created a duplicate group")
        assertTrue(b.pump().last() is ReceiveResult.Stored, "B could not decrypt after retrying both keys")
        assertTrue(c.pump().single() is ReceiveResult.Stored, "C could not decrypt after B recovered")
    }

    private companion object {
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
    }
}
