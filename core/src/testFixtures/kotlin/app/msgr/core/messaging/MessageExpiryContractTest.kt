package app.msgr.core.messaging

import app.msgr.core.chatlist.MessagePreviewLine
import app.msgr.core.chatlist.PreviewKind
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import org.junit.jupiter.api.Test

/**
 * The disappearing-message half of the message-store CONTRACT (MSGR-5.2-ANDROID): the per-row timer columns of
 * migration 0009, the countdown mark-read starts, the expiry reads and deletes ExpiryWorker runs on, the preview
 * rewrite, and default_timer_s seeding a new conversation. Shaped exactly like [MessageStoreContractTest] (kept apart
 * so neither file outgrows the size gate): :core runs it against [InMemoryMessageStore], :app's androidTest against
 * MessageDao over SQLCipher from a JUnit 4 subclass that must re-annotate every method here. MSGR-11.26-ANDROID added
 * the bounded expiry batch, the quote scrub on delete, the paged history read and the one-write preview batch.
 */
abstract class MessageExpiryContractTest {
    /** A fresh, empty store whose new conversations start with [defaultTimerSeconds] (default_timer_s). */
    protected abstract fun newStore(defaultTimerSeconds: Int = 0): MessageStore

    private fun row(
        conversationId: String,
        sentAt: Long,
        senderAci: String = SELF,
        expireAt: Long? = null,
        timer: Int = 0,
        status: MessageStatus = MessageStatus.Sent,
    ) = MessageRow(
        id = "m-$sentAt",
        conversationId = conversationId,
        senderAci = senderAci,
        sentAt = sentAt,
        receivedAt = if (senderAci == SELF) null else sentAt + 1,
        body = "body $sentAt",
        status = status,
        expireAt = expireAt,
        expireTimerSeconds = timer,
    )

    @Test
    open fun theExpiryColumnsRoundTrip() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val written =
            row(conversation.id, T0, senderAci = PEER, expireAt = T0 + 3_600_000, timer = HOUR_SECONDS)
                .copy(readAt = T0 + 50, backupExcluded = true, status = MessageStatus.Read)

        check(store.insertMessage(written, incoming = true)) { "insert refused a new row" }

        val read = store.message(written.id)
        check(read == written) {
            "stored readAt=${written.readAt} timer=${written.expireTimerSeconds} excluded=${written.backupExcluded}, " +
                "read back readAt=${read?.readAt} timer=${read?.expireTimerSeconds} excluded=${read?.backupExcluded}"
        }
    }

    /** An incoming row's countdown starts when it is first displayed: read_at + its own timer. */
    @Test
    open fun markIncomingReadStartsTheCountdownOfATimedRowOnly() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val timed = row(conversation.id, T0 + 1, senderAci = PEER, timer = 30, status = MessageStatus.Delivered)
        val untimed = row(conversation.id, T0 + 2, senderAci = PEER, status = MessageStatus.Delivered)
        store.insertMessage(timed, incoming = true)
        store.insertMessage(untimed, incoming = true)
        check(store.message(timed.id)?.expireAt == null) { "unread expire_at ${store.message(timed.id)?.expireAt}" }

        store.markIncomingRead(conversation.id, PEER, T0 + 500)

        val readTimed = checkNotNull(store.message(timed.id))
        val readUntimed = checkNotNull(store.message(untimed.id))
        check(readTimed.readAt == T0 + 500) { "timed read_at ${readTimed.readAt}" }
        check(readTimed.expireAt == T0 + 500 + 30_000) { "timed expire_at ${readTimed.expireAt}" }
        check(readUntimed.readAt == T0 + 500) { "untimed read_at ${readUntimed.readAt}" }
        check(readUntimed.expireAt == null) { "untimed expire_at ${readUntimed.expireAt}" }
    }

    /**
     * MSGR-6.2-ANDROID: a conversation with many senders (a group) is read whoever sent each row — every incoming
     * unread row starts its own countdown, this account's own rows are left as they are, and unread clears.
     */
    @Test
    open fun markConversationReadStartsTheCountdownOfEverySendersRows() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val unread = { sentAt: Long, sender: String ->
            row(conversation.id, sentAt, senderAci = sender, status = MessageStatus.Delivered)
        }
        val fromPeer = ExpiryRules.incoming(unread(T0 + 1, PEER), 30)
        val fromOther = ExpiryRules.incoming(unread(T0 + 2, OTHER), HOUR_SECONDS)
        val own = row(conversation.id, T0 + 3, expireAt = T0 + 3 + 60_000, timer = 60)
        store.insertMessage(fromPeer, incoming = true)
        store.insertMessage(fromOther, incoming = true)
        store.insertMessage(own, incoming = false)

        val read = store.markConversationRead(conversation.id, SELF, T0 + 500)

        check(read == listOf(fromPeer.sentAt, fromOther.sentAt)) { "marked sentAts $read" }
        val peerRow = checkNotNull(store.message(fromPeer.id))
        val otherRow = checkNotNull(store.message(fromOther.id))
        check(peerRow.status == MessageStatus.Read && peerRow.readAt == T0 + 500) {
            "peer row ${peerRow.status} read_at ${peerRow.readAt}"
        }
        check(peerRow.expireAt == T0 + 500 + 30_000) { "peer row expire_at ${peerRow.expireAt}" }
        check(otherRow.status == MessageStatus.Read && otherRow.readAt == T0 + 500) {
            "other row ${otherRow.status} read_at ${otherRow.readAt}"
        }
        check(otherRow.expireAt == T0 + 500 + HOUR_SECONDS * 1_000L) { "other row expire_at ${otherRow.expireAt}" }
        val ownRow = checkNotNull(store.message(own.id))
        check(ownRow.status == MessageStatus.Sent && ownRow.readAt == null && ownRow.expireAt == own.expireAt) {
            "own row ${ownRow.status} read_at ${ownRow.readAt} expire_at ${ownRow.expireAt}"
        }
        val unreadCount = store.conversation(conversation.id)?.unreadCount
        check(unreadCount == 0) { "unread after mark-read $unreadCount" }
    }

    /** A delivery or read receipt for an outgoing row never moves its expire_at. */
    @Test
    open fun aReceiptLeavesAnOutgoingExpireAtAlone() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val sent = row(conversation.id, T0, expireAt = T0 + 30_000, timer = 30)
        store.insertMessage(sent, incoming = false)

        store.advanceStatus(conversation.id, SELF, listOf(T0), MessageStatus.Read)

        val after = checkNotNull(store.message(sent.id))
        check(after.status == MessageStatus.Read) { "status ${after.status}" }
        check(after.expireAt == T0 + 30_000) { "expire_at after a read receipt ${after.expireAt}" }
    }

    @Test
    open fun expiredMessagesAreThoseDueAndDeleteTakesTheirAttachmentsAndOutboxRows() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val attachment = StoredAttachment(0, pointer(), AttachmentState.Ready, outboxFile = "out-1")
        val due = row(conversation.id, T0 + 1, expireAt = T0 + 1_000, timer = 1).copy(attachments = listOf(attachment))
        val later = row(conversation.id, T0 + 2, expireAt = T0 + 10_000, timer = 10)
        val never = row(conversation.id, T0 + 3)
        listOf(due, later, never).forEach { store.insertMessage(it, incoming = false) }
        store.putOutbox(OutboxEntry(due.id, attempts = 0, nextAttemptAt = T0 + 1))

        val earliest = store.earliestExpireAt()
        val expired = store.expiredMessages(T0 + 2_000, LIMIT)
        check(earliest == T0 + 1_000) { "earliest expire_at $earliest" }
        check(expired.map { it.id } == listOf(due.id)) { "expired ${expired.map { it.id }}" }
        check(expired.single().attachments == listOf(attachment)) { "attachments ${expired.single().attachments}" }

        val deleted = store.deleteMessages(expired.map { it.id })

        check(deleted == 1) { "deleted $deleted" }
        check(store.message(due.id) == null) { "the expired row is still stored" }
        check(store.outbox(due.id) == null) { "the expired row's outbox row is still stored" }
        val left = store.messages(conversation.id).map { it.id }
        check(left == listOf(later.id, never.id)) { "rows left $left" }
        check(store.earliestExpireAt() == T0 + 10_000) { "earliest after delete ${store.earliestExpireAt()}" }
        check(store.expiredMessages(T0 + 2_000, LIMIT).isEmpty()) { "still expired after delete" }
    }

    /**
     * An expired message takes its reactions, edit history and pin with it (MSGR-5.6-ANDROID's tables): nothing of a
     * disappearing message outlives its row. A surviving message keeps its own.
     */
    @Test
    open fun deleteTakesTheReactionsEditsAndPinOfTheExpiredRowOnly() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val due = row(conversation.id, T0, expireAt = T0 + 1_000, timer = 1)
        val kept = row(conversation.id, T0 + 1)
        store.insertMessage(due, incoming = false)
        store.insertMessage(kept, incoming = false)
        listOf(due, kept).forEach { message ->
            store.putReaction(message.id, PEER, "👍")
            store.applyEdit(message.id, "edited ${message.id}", T0 + 2)
            store.putPin(conversation.id, message.id, T0 + 3)
        }

        store.deleteMessages(store.expiredMessages(T0 + 2_000, LIMIT).map { it.id })

        val reactions = store.reactions(listOf(due.id, kept.id))
        check(reactions.keys == setOf(kept.id)) { "reactions left on ${reactions.keys}" }
        check(store.edits(due.id).isEmpty()) { "edit history left ${store.edits(due.id)}" }
        check(store.edits(kept.id).size == 1) { "kept row's edits ${store.edits(kept.id)}" }
        val pinned = store.pins(conversation.id).map { it.messageId }
        check(pinned == listOf(kept.id)) { "pins left $pinned" }
    }

    @Test
    open fun setPreviewRewritesOrClearsThePreviewOnly() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(row(conversation.id, T0 + 5, senderAci = PEER, status = MessageStatus.Delivered), true)
        val before = checkNotNull(store.conversation(conversation.id))

        store.setPreview(conversation.id, MessagePreviewLine(PreviewKind.Text, "older"))
        val rewritten = checkNotNull(store.conversation(conversation.id))
        store.setPreview(conversation.id, null)
        val cleared = checkNotNull(store.conversation(conversation.id))

        check(rewritten.previewText == "older" && rewritten.previewKind == PreviewKind.Text.sql) {
            "rewritten preview ${rewritten.previewKind} '${rewritten.previewText}'"
        }
        check(cleared.previewText == null && cleared.previewKind == null) {
            "cleared preview ${cleared.previewKind} '${cleared.previewText}'"
        }
        check(cleared.unreadCount == before.unreadCount && cleared.lastMessageAt == before.lastMessageAt) {
            "unread ${before.unreadCount}->${cleared.unreadCount}, " +
                "last ${before.lastMessageAt}->${cleared.lastMessageAt}"
        }
    }

    /** MSGR-11.26-ANDROID: one expiry read is a bounded batch, earliest expire_at first, not every due row. */
    @Test
    open fun expiredMessagesReadsAtMostLimitRowsEarliestDueFirst() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        // Sent in one order, due in the reverse one: the batch follows expire_at.
        val rows = (1..5).map { row(conversation.id, T0 + it, expireAt = T0 + 1_000 - it, timer = 1) }
        rows.forEach { store.insertMessage(it, incoming = false) }

        val first = store.expiredMessages(T0 + 2_000, 2).map { it.id }
        store.deleteMessages(first)
        val second = store.expiredMessages(T0 + 2_000, 2).map { it.id }

        check(first == listOf(rows[4].id, rows[3].id)) { "first batch $first" }
        check(second == listOf(rows[2].id, rows[1].id)) { "second batch $second" }
    }

    /**
     * MSGR-11.26-ANDROID: a reply's own copy of the quoted text goes with the quoted message; the quote still names its
     * author and timestamp, a reply in another conversation quoting the same pair keeps its text, and so does a reply
     * quoting a message that stays.
     */
    @Test
    open fun deletingAQuotedMessageClearsTheQuotedTextInItsReplies() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        val timed = row(conversation.id, T0 + 1, senderAci = PEER, expireAt = T0 + 1_000, timer = 1)
        val kept = row(conversation.id, T0 + 2, senderAci = PEER)
        val reply = row(conversation.id, T0 + 3).copy(quote = Quote(timed.sentAt, PEER, "the gate code is 4471"))
        val keptReply = row(conversation.id, T0 + 4).copy(quote = Quote(kept.sentAt, PEER, "see you at six"))
        val elsewhere = row(other.id, T0 + 5).copy(quote = Quote(timed.sentAt, PEER, "elsewhere"))
        listOf(timed, kept, reply, keptReply, elsewhere).forEach { store.insertMessage(it, incoming = false) }

        store.deleteMessages(listOf(timed.id))

        val scrubbed = store.message(reply.id)?.quote
        check(scrubbed == Quote(timed.sentAt, PEER, "")) {
            "reply quote after expiry: ts=${scrubbed?.timestamp} author=${scrubbed?.authorAci} text='${scrubbed?.text}'"
        }
        check(store.message(keptReply.id)?.quote?.text == "see you at six") {
            "reply to a kept message: '${store.message(keptReply.id)?.quote?.text}'"
        }
        check(store.message(elsewhere.id)?.quote?.text == "elsewhere") {
            "reply in another conversation: '${store.message(elsewhere.id)?.quote?.text}'"
        }
    }

    /** MSGR-11.26-ANDROID: the history read back a page at a time, newest pages first, each page oldest first. */
    @Test
    open fun olderMessagesPagesBackThroughTheHistory() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val rows = (1..5).map { row(conversation.id, T0 + it) }
        rows.forEach { store.insertMessage(it, incoming = false) }

        val pages = listOf(0, 2, 4, 5).map { skip -> store.olderMessages(conversation.id, skip, 2).map { it.id } }

        val ids = rows.map { it.id }
        val expected = listOf(ids.subList(3, 5), ids.subList(1, 3), ids.subList(0, 1), emptyList())
        check(pages == expected) { "pages $pages" }
    }

    /** MSGR-11.26-ANDROID: one call rewrites or clears the preview of every conversation named, nothing else. */
    @Test
    open fun setPreviewsWritesEveryNamedConversation() {
        val store = newStore()
        val first = store.directConversation(PEER, T0)
        val second = store.directConversation(OTHER, T0)
        store.insertMessage(row(first.id, T0 + 1, senderAci = PEER, status = MessageStatus.Delivered), true)
        store.insertMessage(row(second.id, T0 + 2, senderAci = OTHER, status = MessageStatus.Delivered), true)

        store.setPreviews(mapOf(first.id to MessagePreviewLine(PreviewKind.Text, "older"), second.id to null))

        val a = checkNotNull(store.conversation(first.id))
        val b = checkNotNull(store.conversation(second.id))
        check(a.previewText == "older" && a.unreadCount == 1) { "first: '${a.previewText}' unread ${a.unreadCount}" }
        check(b.previewText == null && b.previewKind == null) { "second: ${b.previewKind} '${b.previewText}'" }
    }

    /** default_timer_s seeds a NEW conversation; an existing one keeps its own timer. */
    @Test
    open fun aNewConversationStartsWithTheDefaultTimer() {
        val store = newStore(defaultTimerSeconds = WEEK_SECONDS)

        val created = store.directConversation(PEER, T0)
        store.setExpireTimer(created.id, HOUR_SECONDS)
        val again = store.directConversation(PEER, T0 + 1)

        check(created.expireTimerSeconds == WEEK_SECONDS) { "new conversation's timer ${created.expireTimerSeconds}" }
        check(again.expireTimerSeconds == HOUR_SECONDS) { "existing conversation's timer ${again.expireTimerSeconds}" }
    }

    private fun pointer() = AttachmentPointer(
        attachmentId = "att-expiry",
        key = ByteArray(32) { it.toByte() },
        nonce = ByteArray(12) { it.toByte() },
        digest = ByteArray(32) { (-it).toByte() },
        size = 1_000L,
        contentType = "image/jpeg",
        width = 640,
        height = 480,
    )

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val HOUR_SECONDS = 3_600
        const val WEEK_SECONDS = 604_800
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"

        /** A batch bound larger than any test's due rows. */
        const val LIMIT = 100
    }
}
