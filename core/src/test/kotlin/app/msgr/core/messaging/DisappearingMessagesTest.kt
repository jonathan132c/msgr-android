package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ReceiptType
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.TimerChange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Disappearing messages end to end over [FakeRelay] (MSGR-5.2-ANDROID AC1, AC3 and AC5's backup flag): real libsignal
 * sessions, the real outbox and receiver, in-memory stores and a pinned clock. An outgoing row counts down from its
 * sent_at, an incoming one only from when it is first read, and a receipt never moves either.
 */
class DisappearingMessagesTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val mara = Party(MARA, relay, clock)
    private val bob = Party(BOB, relay, clock)

    /** Runs [party]'s outbox at a just-queued row's first attempt time (+1 s), when it is sent. */
    private fun sendQueued(party: Party) {
        party.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
    }

    /** Bob says "hi" to Mara and both pump, so both have a session and a conversation; returns Bob's conversation. */
    private fun settle(): String {
        val conversation = bob.messages.directConversation(MARA, now)
        bob.outbox.enqueue(conversation.id, "hi")
        sendQueued(bob)
        mara.pump()
        bob.pump()
        val maraChat = checkNotNull(mara.messages.findDirectConversation(BOB)).id
        // "hi" opened a message request at Mara's (MSGR-5.6-ANDROID); she accepts it, so what arrives next is read
        // on screen like any chat's — a request never is.
        mara.messages.setRequest(maraChat, false)
        // Mara has seen "hi", so only what a test sends next is unread.
        mara.messages.markIncomingRead(maraChat, BOB, now)
        return conversation.id
    }

    @Test
    fun `a sent message expires 30 s after sent_at, a received one 30 s after it is read, receipts change neither`() {
        val bobChat = settle()
        bob.messages.setExpireTimer(bobChat, 30)
        now += 60_000

        val sent = bob.outbox.enqueue(bobChat, "gone in 30")
        val stored = checkNotNull(bob.messages.message(sent.id))
        assertEquals(sent.sentAt + 30_000, stored.expireAt, "outgoing expire_at")
        assertEquals(30, stored.expireTimerSeconds, "outgoing timer")

        sendQueued(bob)
        now += 2_000
        val received = mara.pump().single()
        val maraRow = checkNotNull(mara.messages.message((received as ReceiveResult.Stored).messageId))
        assertFalse(received.startedCountdown, "an unread arrival reported a started countdown")
        assertNull(maraRow.expireAt, "incoming expire_at before it is read")
        assertNull(maraRow.readAt, "incoming read_at before it is read")
        assertEquals(30, maraRow.expireTimerSeconds, "incoming timer from the content")

        now += 5_000
        val readAt = now
        val read = mara.messages.markIncomingRead(maraRow.conversationId, BOB, readAt)
        val afterRead = checkNotNull(mara.messages.message(maraRow.id))
        assertEquals(listOf(sent.sentAt), read, "rows marked read")
        assertEquals(readAt, afterRead.readAt, "incoming read_at")
        assertEquals(readAt + 30_000, afterRead.expireAt, "incoming expire_at after it is read")

        // Mara's delivery receipt went back on arrival; now her read receipt too. Neither touches Bob's countdown.
        mara.sender.send(BOB, Content.Receipt(ReceiptType.Read, read), now)
        val receipts = bob.pump()
        assertTrue(receipts.all { it is ReceiveResult.StatusAdvanced }, "bob processed the receipts as $receipts")
        val bobRow = checkNotNull(bob.messages.message(sent.id))
        assertEquals(MessageStatus.Read, bobRow.status, "outgoing status after the read receipt")
        assertEquals(sent.sentAt + 30_000, bobRow.expireAt, "outgoing expire_at after the receipts")
    }

    @Test
    fun `a message arriving while its conversation is on screen starts its countdown on arrival`() {
        val bobChat = settle()
        bob.messages.setExpireTimer(bobChat, 30)
        mara.onScreen = checkNotNull(mara.messages.findDirectConversation(BOB)).id
        now += 1_000
        bob.outbox.enqueue(bobChat, "seen at once")
        sendQueued(bob)
        now += 3_000

        val received = mara.pump().single() as ReceiveResult.Stored
        assertTrue(received.startedCountdown, "a timed arrival read on screen reported no countdown")

        val row = checkNotNull(mara.messages.message(received.messageId))
        assertEquals(now, row.readAt, "read_at of a message read on arrival")
        assertEquals(now + 30_000, row.expireAt, "expire_at of a message read on arrival")
    }

    /** MSGR-11.26-ANDROID: an untimed arrival, even on screen, starts no countdown, so the expiry job is not woken. */
    @Test
    fun `an untimed message read on arrival reports no started countdown`() {
        val bobChat = settle()
        mara.onScreen = checkNotNull(mara.messages.findDirectConversation(BOB)).id
        now += 1_000
        bob.outbox.enqueue(bobChat, "no timer here")
        sendQueued(bob)

        val received = mara.pump().single() as ReceiveResult.Stored

        assertFalse(received.startedCountdown, "an untimed arrival reported a started countdown")
        assertNull(mara.messages.message(received.messageId)?.expireAt, "expire_at of an untimed arrival")
    }

    @Test
    fun `a received timer update sets the chat timer and reads as Mara set disappearing messages to 1 week`() {
        settle()
        val bobAtMara = checkNotNull(bob.messages.findDirectConversation(MARA))
        bob.messages.putConversation(bobAtMara.copy(title = "Mara Okafor"))

        mara.sender.send(BOB, Content.TimerUpdate(now, 604_800), now)
        val results = bob.pump()

        assertEquals(listOf(ReceiveResult.TimerUpdated), results, "bob processed the timer update as $results")
        val conversation = checkNotNull(bob.messages.conversation(bobAtMara.id))
        assertEquals(604_800, conversation.expireTimerSeconds, "expire_timer_s")
        val row = bob.messages.messages(conversation.id).single { it.kind == MessageKind.TimerUpdate }
        val text =
            ConversationFormat.timerChange(
                checkNotNull(row.body).toInt(),
                if (row.senderAci == BOB) null else ConversationFormat.firstName(checkNotNull(conversation.title)),
            )
        assertEquals(TimerChange("Mara", "1 week"), text, "the timer row")
    }

    @Test
    fun `a received timer update over 4 weeks is ignored and leaves the chat timer as it was`() {
        settle()
        val bobAtMara = checkNotNull(bob.messages.findDirectConversation(MARA))
        bob.messages.setExpireTimer(bobAtMara.id, 3_600)

        mara.sender.send(BOB, Content.TimerUpdate(now, ExpiryRules.MAX_TIMER_SECONDS + 1), now)
        val results = bob.pump()

        assertEquals(listOf(ReceiveResult.Ignored), results, "bob processed the timer update as $results")
        val conversation = checkNotNull(bob.messages.conversation(bobAtMara.id))
        assertEquals(3_600, conversation.expireTimerSeconds, "expire_timer_s")
        assertTrue(
            bob.messages.messages(conversation.id).none { it.kind == MessageKind.TimerUpdate },
            "no timer row",
        )
    }

    @Test
    fun `turning the timer off sends exactly one timerUpdate of 0 and reads as You turned off disappearing messages`() {
        val bobChat = settle()
        bob.messages.setExpireTimer(bobChat, 604_800)
        val sent = mutableListOf<Content>()
        val recording =
            ContentSender { peer, content, timestamp ->
                sent += content
                bob.sender.send(peer, content, timestamp)
            }
        mara.messages.setExpireTimer(checkNotNull(mara.messages.findDirectConversation(BOB)).id, 604_800)
        val outbox = Outbox(bob.messages, recording, BOB, clock, bob.screenshots)

        val row = outbox.changeTimer(bobChat, 0)
        var next = outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        while (next != null) next = outbox.runDue(next)

        val timerUpdates = sent.filterIsInstance<Content.TimerUpdate>()
        assertEquals(1, timerUpdates.size, "timerUpdate documents sent: $sent")
        assertEquals(0, timerUpdates.single().expireTimerSeconds, "expireTimerSeconds sent")
        assertEquals(row.sentAt, timerUpdates.single().timestamp, "timerUpdate timestamp")
        assertEquals(0, bob.messages.conversation(bobChat)?.expireTimerSeconds, "bob's timer")
        val stored = checkNotNull(bob.messages.message(row.id))
        assertEquals(MessageKind.TimerUpdate, stored.kind, "the local row's kind")
        assertEquals(MessageStatus.Sent, stored.status, "the local row's status")
        assertEquals(
            TimerChange(null, null),
            ConversationFormat.timerChange(checkNotNull(stored.body).toInt(), null),
            "the local row",
        )
        assertEquals(listOf(ReceiveResult.TimerUpdated), mara.pump(), "mara processed it")
        assertEquals(0, mara.messages.findDirectConversation(BOB)?.expireTimerSeconds, "mara's timer")
    }

    @Test
    fun `a message under a timer below one day is backup excluded, one day or off is not`() {
        val bobChat = settle()
        val flags =
            listOf(3_600, 86_400, 0, 30).associateWith { timer ->
                bob.messages.setExpireTimer(bobChat, timer)
                now += 1
                checkNotNull(bob.messages.message(bob.outbox.enqueue(bobChat, "t$timer").id)).backupExcluded
            }

        assertEquals(mapOf(3_600 to true, 86_400 to false, 0 to false, 30 to true), flags, "backup_excluded by timer")
        sendQueued(bob)
        val received = mara.pump().filterIsInstance<ReceiveResult.Stored>()
        val incoming = received.map { checkNotNull(mara.messages.message(it.messageId)) }
        val incomingFlags = incoming.associate { it.body to it.backupExcluded }
        assertEquals(mapOf("t3600" to true, "t86400" to false, "t0" to false, "t30" to true), incomingFlags, "received")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
    }
}
