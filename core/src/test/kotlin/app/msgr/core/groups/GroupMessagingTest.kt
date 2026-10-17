package app.msgr.core.groups

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.ExpiryWorker
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.message.SenderKeyMessage
import java.util.Base64

/**
 * MSGR-6.2-ANDROID AC1: three members A, B and C on real libsignal stores over [FakeRelay] + [FakeGroupServer]. A
 * creates the group, distributes the group key and its sender key 1:1, and sends "hello"; B and C both decrypt it, the
 * relay never saw the name, and after C is removed A's next message uses a new distributionId that C's old
 * GroupCipher cannot open.
 */
class GroupMessagingTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)

    private fun ByteArray.containsSequence(needle: ByteArray): Boolean = (0..size - needle.size).any { start ->
        needle.indices.all { this[start + it] == needle[it] }
    }

    private fun createGroup(): String {
        val created = a.manager.create(NAME, DESCRIPTION, listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val groupId = (created as GroupOutcome.Created).groupId
        listOf(b, c).forEach { member ->
            val results = member.pump()
            assertEquals(
                listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated),
                results,
                "${member.aci} processed the group key and the sender key as $results",
            )
        }
        return groupId
    }

    /** The sender-key message of [groupId]'s latest batch: every device entry must carry the same ciphertext. */
    private fun lastBatchMessage(groupId: String): Pair<ByteArray, Set<String>> {
        val batch = server.batches(groupId).last()
        val contents = batch.messages.map { it.content }.toSet()
        assertEquals(1, contents.size, "a batch carried ${contents.size} different ciphertexts")
        return Base64.getDecoder().decode(contents.single()) to batch.messages.map { it.destinationAci }.toSet()
    }

    @Test
    fun `B and C both decrypt hello, and the posted stateCiphertext does not carry the group name`() {
        val groupId = createGroup()

        val sent = a.manager.send(groupId, "hello")

        assertEquals(GroupOutcome.Done, sent, "A's send")
        listOf(b, c).forEach { member ->
            val results = member.pump()
            assertTrue(results.single() is ReceiveResult.Stored, "${member.aci} processed hello as $results")
            val bodies = member.party.messages.messages(groupId).map { it.body }
            assertEquals(listOf("hello"), bodies, "${member.aci}'s group conversation")
            assertEquals(NAME, member.groups.group(groupId)?.state?.name, "${member.aci} opened the group state")
            assertEquals(NAME, member.party.messages.conversation(groupId)?.title, "${member.aci}'s conversation title")
        }
        val states = server.createdStates()
        assertEquals(1, states.size, "POST /groups calls: ${states.size}")
        assertFalse(states.single().containsSequence(NAME.toByteArray()), "stateCiphertext carries the group name")
        val description = DESCRIPTION.toByteArray()
        assertFalse(states.single().containsSequence(description), "stateCiphertext carries the description")
        val (wire, _) = lastBatchMessage(groupId)
        assertFalse(wire.containsSequence("hello".toByteArray()), "the group envelope carries 'hello'")
    }

    @Test
    fun `after C is removed, A's next message uses a new distributionId that C's old GroupCipher cannot open`() {
        val groupId = createGroup()
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "hello"), "A's first send")
        b.pump()
        c.pump()
        val (first, firstTo) = lastBatchMessage(groupId)
        val firstId = SenderKeyMessage(first).distributionId
        assertEquals(setOf(B, C), firstTo, "the first batch's members")

        val removed = a.manager.remove(groupId, C)

        assertTrue(removed is GroupOutcome.Patched, "remove answered $removed")
        assertEquals(listOf(ReceiveResult.GroupUpdated, ReceiveResult.GroupUpdated), b.pump(), "B's new keys")
        now += 1_000
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "after"), "A's send after the removal")
        val (second, secondTo) = lastBatchMessage(groupId)
        val secondId = SenderKeyMessage(second).distributionId
        assertNotEquals(firstId, secondId, "A kept distributionId $firstId after removing C")
        assertEquals(setOf(B), secondTo, "the batch after the removal went to $secondTo")
        assertThrows<NoSessionException>("C's old GroupCipher opened the new message") {
            GroupCipher(c.party.protocol, SignalProtocolAddress(A, 1)).decrypt(second)
        }
        val afterResults = b.pump()
        assertTrue(afterResults.single() is ReceiveResult.Stored, "B processed the later message as $afterResults")
        assertEquals(listOf("hello", "after"), b.party.messages.messages(groupId).map { it.body }, "B's rows")
        assertNotEquals(
            GroupDistribution.initialId(groupId),
            b.groups.group(groupId)?.distributionId,
            "B kept its sender key after learning C was removed",
        )
    }

    @Test
    fun `the keys travel 1 to 1 before the first group batch, and a removed member gets no later batch`() {
        val groupId = createGroup()
        a.manager.remove(groupId, C)
        b.pump()

        a.manager.send(groupId, "after")

        assertTrue(relay.pending(C, 1).isEmpty(), "C's mailbox got ${relay.pending(C, 1).size} envelopes")
        val batchPath = "/groups/$groupId/messages"
        val firstBatch = relay.calls.indexOfFirst { it.method == HttpMethod.PUT && it.path == batchPath }
        val oneToOne = relay.calls.indexOfFirst { it.method == HttpMethod.PUT && it.path == "/messages/$B" }
        assertTrue(oneToOne in 0 until firstBatch, "1:1 legs at $oneToOne, first batch at $firstBatch")
    }

    @Test
    fun `a member that cannot send by sendMessages admins is refused with no request, and an admin still sends`() {
        val groupId = createGroup()
        assertTrue(
            a.manager.setPermission(groupId, GroupPermission.SendMessages, PermissionLevel.Admins) is
                GroupOutcome.Patched,
            "permission change",
        )
        val adopted = b.manager.refresh(groupId)
        assertEquals(PermissionLevel.Admins, adopted?.permissions?.sendMessages, "B's view of sendMessages")
        val calls = relay.calls.size

        assertEquals(GroupFailure.NotAllowed, b.manager.send(groupId, "may I?"), "B's send")

        assertEquals(calls, relay.calls.size, "B's refused send made ${relay.calls.size - calls} requests")
        assertTrue(b.party.messages.messages(groupId).isEmpty(), "B stored a refused message")
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "announcement"), "the admin's send")
    }

    @Test
    fun `a 403 on the group batch marks the group left`() {
        val groupId = createGroup()
        server.groups.getValue(groupId).members.remove(A)

        val sent = a.manager.send(groupId, "anyone?")

        assertEquals(GroupFailure.Left, sent, "the send after being removed")
        assertEquals(GroupStatus.Left, a.groups.group(groupId)?.status, "A's group status")
        assertEquals(GroupComposerMode.Left, GroupInfoRules.composerMode(checkNotNull(a.groups.group(groupId)), A))
    }

    @Test
    fun `a new device of a member is found through the 409 and gets the sender key before the retry`() {
        val groupId = createGroup()
        // A linked device: same account, same identity key, its own registration and pre-keys.
        Party(B, relay, clock, deviceId = 2, identity = b.party.protocol.identityKeyPair)

        val sent = a.manager.send(groupId, "hello")

        assertEquals(GroupOutcome.Done, sent, "the send after B added a device")
        val retried = server.batches(groupId).last().messages
        val devices = retried.map { it.destinationAci to it.destinationDeviceId }.toSet()
        assertEquals(setOf(B to 1, B to 2, C to 1), devices, "the retried batch")
    }

    @Test
    fun `a sender-key message from someone not on the roster is ignored`() {
        val groupId = createGroup()
        val outsider = GroupParty(D, relay, clock)
        val document = ContentCodec.encode(Content.Text(now, "spoof"))
        val ciphertext = GroupCipher(outsider.party.protocol, SignalProtocolAddress(D, 1))
        GroupSessionBuilder(outsider.party.protocol)
            .create(SignalProtocolAddress(D, 1), GroupDistribution.initialId(groupId))
        val bytes = ciphertext.encrypt(GroupDistribution.initialId(groupId), document).serialize()
        relay.deliver(
            B,
            1,
            IncomingEnvelope(
                "spoof-guid",
                "ciphertext",
                D,
                1,
                now,
                Base64.getEncoder().encodeToString(bytes),
                groupId,
            ),
        )

        assertEquals(listOf(ReceiveResult.Ignored), b.pump(), "B's handling of an outsider's group message")
        assertTrue(b.party.messages.messages(groupId).isEmpty(), "B stored an outsider's message")
    }

    @Test
    fun `a group message mentioning you sets the chat-list @ badge and previews as @you`() {
        val groupId = createGroup()
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "welcome"), "A's first send")
        b.pump()
        a.pump()
        now += 1_000

        val sent = b.manager.send(groupId, "@Alice can you bring the minutes?", mentions = listOf(A))

        assertEquals(GroupOutcome.Done, sent, "B's send")
        val results = a.pump()
        assertTrue(results.last() is ReceiveResult.Stored, "A processed the mention as $results")
        val row = checkNotNull(a.party.messages.conversation(groupId))
        assertTrue(ChatListFormat.hasMention(row), "A's chat-list row carries no @ badge: ${row.previewMeta}")
        assertEquals("@you: @Alice can you bring the minutes?", ChatListFormat.preview(row).text, "A's preview")
        c.pump()
        val other = checkNotNull(c.party.messages.conversation(groupId))
        assertFalse(ChatListFormat.hasMention(other), "C got an @ badge for A's mention")
    }

    /**
     * A timed group text starts its countdown when the group is on screen, like a 1:1 one: the screen's mark-read
     * (no read receipt) sets read_at + the row's timer, so ExpiryWorker deletes it once the timer has run.
     */
    @Test
    fun `a timed group message read on screen is deleted once its timer has run`() {
        val groupId = createGroup()
        val timerSet = a.manager.setTimer(groupId, TIMER_SECONDS)
        assertTrue(timerSet is GroupOutcome.Patched, "A's timer change answered $timerSet")
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "self-destructs"), "A's timed send")
        assertTrue(b.pump().last() is ReceiveResult.Stored, "B stored the timed message")
        val stored = b.party.messages.messages(groupId).single()
        assertEquals(TIMER_SECONDS, stored.expireTimerSeconds, "B's row timer")
        assertEquals(null, stored.expireAt, "B's unread row is already counting down")
        now += 1_000
        val readAt = now

        b.party.messages.markConversationRead(groupId, B, readAt)
        now += TIMER_SECONDS * 1_000L + 1
        ExpiryWorker(b.party.messages, B, clock).runOnce()

        assertTrue(
            b.party.messages.messages(groupId).isEmpty(),
            "B's timed group row outlived its timer: ${b.party.messages.messages(groupId).map { it.expireAt }}",
        )
    }

    private companion object {
        const val TIMER_SECONDS = 30
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val NAME = "Tenants Union"
        const val DESCRIPTION = "Building updates and meeting notes"
    }
}
