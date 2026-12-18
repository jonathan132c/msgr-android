package app.msgr.core.messaging

import app.msgr.core.blocks.DefaultBlocksClient
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatListFilter
import app.msgr.core.content.Content
import app.msgr.core.content.TypingAction
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-5.6-ANDROID AC4 over real libsignal sessions ([FakeRelay] + [Party]): a first message from an unknown aci
 * opens a message request that sends nothing back; Accept sends ONE delivery receipt naming the held messages; Block
 * is PUT /accounts/blocks/{aci}, refuses sends without any HTTP call, and acknowledges a later envelope without ever
 * decrypting it.
 */
class MessageRequestTest {
    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val self = Party(SELF, relay, clock)
    private val stranger = Party(STRANGER, relay, clock)
    private val requests = MessageRequests(self.messages, self.sender, DefaultBlocksClient(self.http), clock)

    /** The stranger sends [body] at the current time and self processes it; returns self's stored row. */
    private fun strangerSends(body: String): MessageRow {
        val chat = stranger.messages.directConversation(SELF, now)
        stranger.outbox.enqueue(chat.id, body)
        stranger.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val got = self.pump()
        val stored = got.single() as? ReceiveResult.Stored ?: error("self processed the text as $got")
        return checkNotNull(self.messages.message(stored.messageId))
    }

    private fun selfPuts() = relay.putsFrom(SELF, STRANGER)

    @Test
    fun `a first message from an unknown aci is a request and produces no receipt content`() {
        val first = strangerSends("hello?")
        now += 1_000
        self.onScreen = first.conversationId
        strangerSends("are you there?")

        val conversation = checkNotNull(self.messages.conversation(first.conversationId))
        assertTrue(conversation.request, "the new conversation is not a request")
        assertTrue(selfPuts().isEmpty(), "self sent ${selfPuts().size} batches to the requester")
        assertTrue(stranger.pump().isEmpty(), "the requester received content")
        assertTrue(
            ChatListFilter.visible(listOf(conversation), ChatFilter.All, "", emptySet()).isEmpty(),
            "a request is listed",
        )
        assertEquals(1, ChatListFilter.requestCount(listOf(conversation)), "the request banner's N")
    }

    @Test
    fun `no typing indicator is sent for a request conversation`() {
        val first = strangerSends("hello?")
        val sent = mutableListOf<Content.Typing>()
        val typing = TypingSender(object : MessagingPrefs {}, clock) { _, content -> sent += content }

        typing.onTextChanged(checkNotNull(self.messages.conversation(first.conversationId)), "h")

        assertTrue(sent.isEmpty(), "typing sent for a request: ${sent.map { it.action }}")
        val accepted = checkNotNull(self.messages.conversation(first.conversationId)).copy(request = false)
        typing.onTextChanged(accepted, "h")
        assertEquals(listOf(TypingAction.Started), sent.map { it.action }, "typing once accepted")
    }

    @Test
    fun `accept sends one delivery receipt listing every held timestamp`() {
        val first = strangerSends("hello?")
        now += 1_000
        val second = strangerSends("are you there?")

        val result = requests.accept(first.conversationId)

        assertEquals(RequestActionResult.Done(receiptSent = true), result, "accept")
        assertFalse(checkNotNull(self.messages.conversation(first.conversationId)).request, "still a request")
        assertEquals(1, selfPuts().size, "batches self sent on accept")
        val strangerGot = stranger.pump()
        assertEquals(listOf(ReceiveResult.StatusAdvanced(2)), strangerGot, "the requester processed $strangerGot")
        val statuses = stranger.messages.messages(stranger.messages.directConversation(SELF, now).id)
        assertEquals(
            listOf(first.sentAt to MessageStatus.Delivered, second.sentAt to MessageStatus.Delivered),
            statuses.map { it.sentAt to it.status },
            "the requester's rows after the one receipt",
        )
        assertEquals(RequestActionResult.Done(), requests.accept(first.conversationId), "a second accept")
        assertEquals(1, selfPuts().size, "a second accept sent another receipt")
    }

    @Test
    fun `block issues PUT accounts-blocks, refuses sends with no HTTP call and drops a later envelope undecrypted`() {
        val first = strangerSends("hello?")

        val blocked = requests.block(STRANGER)
        val put = relay.calls.filter { it.callerAci == SELF && it.method == HttpMethod.PUT && "blocks" in it.path }
        val callsBefore = relay.calls.size
        val send = self.sender.send(STRANGER, Content.Text(now, "hi"), now)

        assertEquals(RequestActionResult.Done(), blocked, "block")
        assertEquals(listOf("/accounts/blocks/$STRANGER"), put.map { it.path }, "block requests")
        assertEquals(setOf(STRANGER), relay.blocksOf(SELF), "the relay's block list")
        val conversation = checkNotNull(self.messages.conversation(first.conversationId))
        assertTrue(conversation.blocked, "conversations.blocked")
        assertTrue(
            ChatListFilter.visible(listOf(conversation), ChatFilter.All, "", emptySet()).isEmpty(),
            "the row is shown",
        )
        assertEquals(0, ChatListFilter.requestCount(listOf(conversation)), "a blocked request is counted")
        assertEquals(SendResult.Blocked, send, "send to a blocked aci")
        assertEquals(callsBefore, relay.calls.size, "calls made by the refused send: ${relay.calls.drop(callsBefore)}")

        now += 1_000
        val chat = stranger.messages.directConversation(SELF, now)
        stranger.outbox.enqueue(chat.id, "let me in")
        stranger.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())
        val envelope = relay.drain(SELF, 1).single()
        val outcome = EnvelopeProcessor(self.receiver, self.messages, clock).process(envelope)
        val rows = self.messages.messages(first.conversationId)

        assertEquals(EnvelopeOutcome.Ack(ReceiveResult.Blocked), outcome, "the later envelope")
        assertTrue(self.messages.isProcessed(envelope.guid.lowercase()), "the envelope was not recorded for its ack")
        assertFalse(self.messages.isQuarantined(envelope.guid.lowercase()), "the envelope was decrypted and failed")
        assertEquals(listOf(first.id), rows.map { it.id }, "rows stored from a blocked sender")
        // Proof decrypt never ran: had SessionCipher.decrypt consumed this message's key, a second decrypt of the SAME
        // envelope would be a Duplicate. Unblocked locally, it decrypts for the first time.
        self.messages.setBlocked(STRANGER, blocked = false, now = now)
        val firstDecrypt = self.receiver.process(envelope)
        assertTrue(firstDecrypt is ReceiveResult.Stored, "the blocked envelope was already decrypted: $firstDecrypt")
    }

    @Test
    fun `a blocked peer's queued message fails at once instead of being retried`() {
        val first = strangerSends("hello?")
        requests.accept(first.conversationId)
        requests.block(STRANGER)
        val mine = self.outbox.enqueue(first.conversationId, "go away")

        self.outbox.runDue(now + Outbox.ATTEMPT_AT_MS.first())

        assertEquals(MessageStatus.Failed, self.messages.message(mine.id)?.status, "status of a send to a blocked aci")
        assertEquals(null, self.messages.outbox(mine.id), "outbox row left for a blocked aci")
    }

    @Test
    fun `report blocks and records a local report, and unblock and reconcile follow the relay both ways`() {
        val first = strangerSends("hello?")

        val reported = requests.report(STRANGER)
        val reports = self.messages.reports(STRANGER)
        val unblocked = requests.unblock(STRANGER)
        val afterUnblock = checkNotNull(self.messages.conversation(first.conversationId)).blocked
        relay.blocksOf(SELF) += OTHER
        relay.blocksOf(SELF) += STRANGER
        val reconciled = requests.reconcile()
        relay.blocksOf(SELF) -= STRANGER
        requests.reconcile()

        assertEquals(RequestActionResult.Done(), reported, "report")
        assertEquals(listOf(T0), reports, "reports rows")
        assertEquals(RequestActionResult.Done(), unblocked, "unblock")
        assertFalse(afterUnblock, "still blocked after unblock")
        val delete = relay.calls.filter { it.method == HttpMethod.DELETE }.map { it.path }
        assertEquals(listOf("/accounts/blocks/$STRANGER"), delete, "DELETE requests")
        assertEquals(RequestActionResult.Done(), reconciled, "reconcile")
        assertEquals(listOf(OTHER), self.messages.blockedConversations().map { it.peerAci }, "blocked after reconcile")
        assertFalse(checkNotNull(self.messages.conversation(first.conversationId)).blocked, "reconcile left it blocked")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val STRANGER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
    }
}
