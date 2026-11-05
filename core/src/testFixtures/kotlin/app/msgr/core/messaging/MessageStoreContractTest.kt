package app.msgr.core.messaging

import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.chatlist.PreviewKind
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.profile.ContactTitle
import org.junit.jupiter.api.Test

/**
 * The message-store CONTRACT (MSGR-3.6-ANDROID): what any [MessageStore] must do for the sender, receiver and outbox
 * rules to hold. :core runs it against [InMemoryMessageStore]; :app's androidTest runs the SAME methods against
 * MessageDao over SQLCipher from a JUnit 4 subclass that re-annotates each override — shaped exactly like
 * ProtocolStoreContractTest: `open` camelCase methods (D8 rejects spaces below API 30) and plain `check`s carrying
 * the actual values. A JUnit 4 subclass must re-annotate every NEW method here, or the device silently skips it.
 */
abstract class MessageStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): MessageStore

    private fun outgoing(
        conversationId: String,
        sentAt: Long,
        status: MessageStatus = MessageStatus.Sending,
    ) = MessageRow(
        id = "out-$sentAt",
        conversationId = conversationId,
        senderAci = SELF,
        sentAt = sentAt,
        body = "out $sentAt",
        status = status,
    )

    private fun incoming(
        conversationId: String,
        sentAt: Long,
    ) = MessageRow(
        id = "in-$sentAt",
        conversationId = conversationId,
        senderAci = PEER,
        sentAt = sentAt,
        receivedAt = sentAt + 1,
        body = "in $sentAt",
        status = MessageStatus.Delivered,
    )

    @Test
    open fun directConversationIsCreatedOnceAndFoundAgain() {
        val store = newStore()
        val first = store.directConversation(PEER, T0)
        val second = store.directConversation(PEER, T0 + 1)

        check(first.id == second.id) { "a second call made a second conversation: ${first.id} vs ${second.id}" }
        check(first.peerAci == PEER) { "peer is ${first.peerAci}" }
        check(store.conversation(first.id)?.expireTimerSeconds == 0) {
            "a new conversation's timer is ${store.conversation(first.id)?.expireTimerSeconds}"
        }
    }

    /** MSGR-11.18-ANDROID: the receiver looks a receipt's conversation up without ever creating one. */
    @Test
    open fun findDirectConversationIsALookupOnly() {
        val store = newStore()

        val before = store.findDirectConversation(PEER)
        val again = store.findDirectConversation(PEER)
        check(before == null) { "an unknown peer found conversation ${before?.id}" }
        check(again == null) { "a lookup created conversation ${again?.id}" }

        val created = store.directConversation(PEER, T0)
        val found = store.findDirectConversation(PEER)
        check(found?.id == created.id) { "lookup found ${found?.id}, created ${created.id}" }
    }

    /** MSGR-11.18-ANDROID: a conversation created as a request is one; an existing one is never turned into one. */
    @Test
    open fun aConversationCreatedAsARequestIsOneAndAnExistingOneIsUnchanged() {
        val store = newStore()

        val created = store.directConversation(PEER, T0, request = true)
        val again = store.directConversation(PEER, T0 + 1, request = false)
        val plain = store.directConversation(OTHER, T0)
        val plainAgain = store.directConversation(OTHER, T0 + 1, request = true)

        check(created.request) { "a conversation created as a request is not one" }
        check(again.id == created.id && again.request) { "re-finding changed it: ${again.id} request=${again.request}" }
        check(!plain.request) { "a default conversation is a request" }
        check(!plainAgain.request) { "asking for a request turned an existing conversation into one" }
    }

    @Test
    open fun aMessageRoundTripsEveryColumn() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row =
            MessageRow(
                id = "m1",
                conversationId = conversation.id,
                senderAci = PEER,
                sentAt = T0,
                receivedAt = T0 + 5,
                body = "Did the draft agreement come through? é /",
                status = MessageStatus.Delivered,
                quote = Quote(T0 - 10, SELF, "quoted"),
                editedAt = T0 + 7,
                expireAt = T0 + 9,
                kind = MessageKind.Text,
            )

        check(store.insertMessage(row, incoming = true)) { "insert refused a new row" }

        val read = store.message("m1")
        check(read == row) { "stored $row, read back $read (quote ${read?.quote}, body equal ${read?.body == row.body})" }
    }

    @Test
    open fun aRepeatedIncomingMessageIsIgnored() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        check(store.insertMessage(incoming(conversation.id, T0), incoming = true)) { "first insert refused" }

        val again = store.insertMessage(incoming(conversation.id, T0).copy(id = "other"), incoming = true)

        check(!again) { "the same sender + sentAt was stored twice" }
        val rows = store.messages(conversation.id)
        check(rows.size == 1) { "conversation holds ${rows.size} rows: $rows" }
        val unread = store.conversation(conversation.id)?.unreadCount
        check(unread == 1) { "unread count $unread after a duplicate" }
    }

    @Test
    open fun anIncomingTextBecomesThePreviewAndCountsAsUnread() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)

        store.insertMessage(incoming(conversation.id, T0 + 100), incoming = true)
        store.insertMessage(outgoing(conversation.id, T0 + 200), incoming = false)

        val after = checkNotNull(store.conversation(conversation.id))
        check(after.previewText == "out ${T0 + 200}") { "preview is '${after.previewText}'" }
        check(after.lastMessageAt == T0 + 200) { "last message at ${after.lastMessageAt}" }
        check(after.unreadCount == 1) { "unread count ${after.unreadCount}" }
    }

    /**
     * MSGR-2.6-ANDROID: the safety-number change notice round-trips its kind, sorts above a message with the same
     * sentAt that was inserted after it, and is neither the preview nor unread.
     */
    @Test
    open fun aSafetyNumberChangeNoticeRoundTripsAndIsNeitherPreviewNorUnread() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0 + 100), incoming = true)
        val before = checkNotNull(store.conversation(conversation.id))
        val notice =
            MessageRow(
                id = "notice",
                conversationId = conversation.id,
                senderAci = PEER,
                sentAt = T0 + 200,
                receivedAt = T0 + 201,
                kind = MessageKind.SafetyNumberChange,
            )

        check(store.insertMessage(notice, incoming = false)) { "the notice was refused" }
        store.insertMessage(incoming(conversation.id, T0 + 200), incoming = true)

        val read = store.message("notice")
        check(read?.kind == MessageKind.SafetyNumberChange && read.body == null) { "notice read back as $read" }
        val order = store.messages(conversation.id).map { it.id }
        check(order == listOf("in-${T0 + 100}", "notice", "in-${T0 + 200}")) { "order is $order" }
        val after = checkNotNull(store.conversation(conversation.id))
        check(after.previewText == "in ${T0 + 200}") { "preview is '${after.previewText}'" }
        check(after.unreadCount == before.unreadCount + 1) { "unread ${before.unreadCount} -> ${after.unreadCount}" }
    }

    /**
     * MSGR-6.4-ANDROID: a "You added …" row round-trips its kind and its names body, and is neither the preview nor
     * unread — the group's last message stays the chat-list line.
     */
    @Test
    open fun aMembersAddedRowRoundTripsItsNamesAndIsNeitherPreviewNorUnread() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0 + 100), incoming = true)
        val before = checkNotNull(store.conversation(conversation.id))
        val added =
            MessageRow(
                id = "added",
                conversationId = conversation.id,
                senderAci = SELF,
                sentAt = T0 + 200,
                receivedAt = T0 + 200,
                body = """["Mara","Jonas"]""",
                kind = MessageKind.MembersAdded,
            )

        check(store.insertMessage(added, incoming = false)) { "the members-added row was refused" }

        val read = store.message("added")
        check(read?.kind == MessageKind.MembersAdded) { "read back as kind ${read?.kind}" }
        check(read?.body == """["Mara","Jonas"]""") { "body read back as ${read?.body}" }
        val after = checkNotNull(store.conversation(conversation.id))
        check(after.previewText == before.previewText) { "preview '${before.previewText}' -> '${after.previewText}'" }
        check(after.unreadCount == before.unreadCount) { "unread ${before.unreadCount} -> ${after.unreadCount}" }
        check(after.lastMessageAt == before.lastMessageAt) { "last ${before.lastMessageAt} -> ${after.lastMessageAt}" }
    }

    @Test
    open fun messagesComeBackOldestFirst() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0 + 30), incoming = false)
        store.insertMessage(incoming(conversation.id, T0 + 10), incoming = true)
        store.insertMessage(outgoing(conversation.id, T0 + 20), incoming = false)

        val order = store.messages(conversation.id).map { it.sentAt - T0 }

        check(order == listOf(10L, 20L, 30L)) { "order is $order" }
    }

    /** MSGR-11.18-ANDROID: the conversation screen's bounded window — the newest [limit] rows, still oldest first. */
    @Test
    open fun latestMessagesIsTheNewestWindowOldestFirst() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        listOf(40L, 10L, 30L, 20L).forEach {
            store.insertMessage(outgoing(conversation.id, T0 + it), incoming = false)
        }
        store.insertMessage(outgoing(other.id, T0 + 50).copy(id = "other"), incoming = false)

        val window = store.latestMessages(conversation.id, 2).map { it.sentAt - T0 }
        val wide = store.latestMessages(conversation.id, 10).map { it.sentAt - T0 }

        check(window == listOf(30L, 40L)) { "window of 2 is $window" }
        check(wide == listOf(10L, 20L, 30L, 40L)) { "window wider than the history is $wide" }
    }

    @Test
    open fun aStatusNeverMovesBackwards() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0), incoming = false)

        store.advanceStatus("out-$T0", MessageStatus.Sent)
        store.advanceStatus(conversation.id, SELF, listOf(T0), MessageStatus.Delivered)
        store.advanceStatus(conversation.id, SELF, listOf(T0), MessageStatus.Read)
        val late = store.advanceStatus(conversation.id, SELF, listOf(T0), MessageStatus.Delivered)
        store.advanceStatus("out-$T0", MessageStatus.Sent)

        val status = store.message("out-$T0")?.status
        check(status == MessageStatus.Read) { "a late delivery/sent moved Read back to $status" }
        check(late == 0) { "a late delivery reported $late changed rows" }
    }

    @Test
    open fun aReceiptOnlyMovesTheNamedMessagesOfThatSender() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0 + 1, MessageStatus.Sent), incoming = false)
        store.insertMessage(outgoing(conversation.id, T0 + 2, MessageStatus.Sent), incoming = false)
        store.insertMessage(incoming(conversation.id, T0 + 1), incoming = true)

        val changed = store.advanceStatus(conversation.id, SELF, listOf(T0 + 1), MessageStatus.Delivered)

        check(changed == 1) { "receipt changed $changed rows" }
        check(store.message("out-${T0 + 2}")?.status == MessageStatus.Sent) {
            "an unnamed message moved to ${store.message("out-${T0 + 2}")?.status}"
        }
        check(store.message("in-${T0 + 1}")?.status == MessageStatus.Delivered) {
            "the peer's own message moved to ${store.message("in-${T0 + 1}")?.status}"
        }
    }

    /** MSGR-11.18-ANDROID: a receipt naming no timestamps changes nothing (the SQL store must not build `IN ()`). */
    @Test
    open fun aReceiptNamingNoTimestampsChangesNothing() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0, MessageStatus.Sent), incoming = false)

        val changed = store.advanceStatus(conversation.id, SELF, emptyList(), MessageStatus.Delivered)

        check(changed == 0) { "an empty receipt changed $changed rows" }
        val status = store.message("out-$T0")?.status
        check(status == MessageStatus.Sent) { "an empty receipt moved the row to $status" }
    }

    @Test
    open fun failedIsStickyUntilRetryAndRetryKeepsSentAt() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0), incoming = false)

        store.advanceStatus("out-$T0", MessageStatus.Failed)
        store.advanceStatus(conversation.id, SELF, listOf(T0), MessageStatus.Delivered)
        val stuck = store.message("out-$T0")?.status
        check(stuck == MessageStatus.Failed) { "a receipt moved a failed message to $stuck" }

        check(store.retryFailed("out-$T0")) { "retryFailed refused a failed message" }
        val retried = checkNotNull(store.message("out-$T0"))
        check(retried.status == MessageStatus.Sending) { "after retry the status is ${retried.status}" }
        check(retried.sentAt == T0) { "retry changed sent_at to ${retried.sentAt}" }
        check(!store.retryFailed("out-$T0")) { "retryFailed accepted a message that is not failed" }
    }

    @Test
    open fun aSentMessageNeverBecomesFailed() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(outgoing(conversation.id, T0, MessageStatus.Sent), incoming = false)

        val status = store.advanceStatus("out-$T0", MessageStatus.Failed)

        check(status == MessageStatus.Sent) { "a sent message became $status" }
    }

    @Test
    open fun markIncomingReadReturnsEachUnreadTimestampOnceAndClearsTheCount() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0 + 2), incoming = true)
        store.insertMessage(incoming(conversation.id, T0 + 1), incoming = true)
        store.insertMessage(outgoing(conversation.id, T0 + 3), incoming = false)

        val first = store.markIncomingRead(conversation.id, PEER, T0 + 10)
        val second = store.markIncomingRead(conversation.id, PEER, T0 + 10)

        check(first == listOf(T0 + 1, T0 + 2)) { "first markIncomingRead returned $first" }
        check(second.isEmpty()) { "second markIncomingRead returned $second" }
        check(store.message("in-${T0 + 1}")?.status == MessageStatus.Read) { "row not read" }
        val unread = store.conversation(conversation.id)?.unreadCount
        check(unread == 0) { "unread count is $unread" }
    }

    @Test
    open fun theExpireTimerIsStoredOnTheConversation() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)

        store.setExpireTimer(conversation.id, WEEK_SECONDS)

        val timer = store.conversation(conversation.id)?.expireTimerSeconds
        check(timer == WEEK_SECONDS) { "timer is $timer" }
    }

    @Test
    open fun theOutboxHandsOutDueRowsEarliestFirst() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        listOf(30L, 10L, 20L).forEach { offset ->
            store.insertMessage(outgoing(conversation.id, T0 + offset), incoming = false)
            store.putOutbox(OutboxEntry("out-${T0 + offset}", attempts = 0, nextAttemptAt = T0 + offset))
        }

        val due = store.dueOutbox(T0 + 25).map { it.messageId }
        check(due == listOf("out-${T0 + 10}", "out-${T0 + 20}")) { "due at +25: $due" }
        check(store.nextOutboxAttemptAt() == T0 + 10) { "next attempt at ${store.nextOutboxAttemptAt()}" }

        store.putOutbox(OutboxEntry("out-${T0 + 10}", attempts = 2, nextAttemptAt = T0 + 40))
        check(store.outbox("out-${T0 + 10}") == OutboxEntry("out-${T0 + 10}", 2, T0 + 40)) {
            "replaced entry reads ${store.outbox("out-${T0 + 10}")}"
        }
        store.removeOutbox("out-${T0 + 20}")
        store.removeOutbox("out-${T0 + 30}")
        check(store.nextOutboxAttemptAt() == T0 + 40) { "next attempt after removals ${store.nextOutboxAttemptAt()}" }
        store.removeOutbox("out-${T0 + 10}")
        check(store.nextOutboxAttemptAt() == null) { "empty outbox reports ${store.nextOutboxAttemptAt()}" }
    }

    @Test
    open fun anEnvelopeGuidIsRecordedWithItsInsert() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        check(!store.isProcessed(GUID)) { "a fresh store already knows $GUID" }

        val inserted = store.insertMessage(incoming(conversation.id, T0), incoming = true, envelopeGuid = GUID)

        check(inserted) { "insert with a guid refused a new row" }
        check(store.isProcessed(GUID)) { "the guid was not recorded with its insert" }
        check(!store.isQuarantined(GUID)) { "a stored envelope reads as quarantined" }
        check(!store.isProcessed(OTHER_GUID)) { "an unrelated guid reads as processed" }
    }

    @Test
    open fun aDuplicateInsertStillRecordsItsGuid() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0), incoming = true)

        val again =
            store.insertMessage(
                incoming(conversation.id, T0).copy(id = "other"),
                incoming = true,
                envelopeGuid = GUID,
            )

        check(!again) { "the duplicate was stored" }
        check(store.isProcessed(GUID)) { "a refused duplicate did not record its guid" }
        val rows = store.messages(conversation.id).size
        check(rows == 1) { "conversation holds $rows rows" }
    }

    @Test
    open fun recordProcessedKeepsTheFirstRowAndItsQuarantineFlag() {
        val store = newStore()

        store.recordProcessed(GUID, T0, quarantined = true)
        store.recordProcessed(GUID, T0 + 1, quarantined = false)
        store.recordProcessed(OTHER_GUID, T0, quarantined = false)

        check(store.isProcessed(GUID)) { "quarantined guid not recorded" }
        check(store.isQuarantined(GUID)) { "a second record overwrote the quarantine flag" }
        check(!store.isQuarantined(OTHER_GUID)) { "a clean guid reads as quarantined" }
        check(store.pruneProcessedBefore(T0 + 1) == 2) { "the first row's processed_at was replaced" }
    }

    @Test
    open fun pruneDeletesOnlyRowsOlderThanTheCutoff() {
        val store = newStore()
        store.recordProcessed(GUID, T0 - 1, quarantined = false)
        store.recordProcessed(OTHER_GUID, T0, quarantined = true)

        val pruned = store.pruneProcessedBefore(T0)

        check(pruned == 1) { "pruned $pruned rows" }
        check(!store.isProcessed(GUID)) { "a row older than the cutoff survived" }
        check(store.isProcessed(OTHER_GUID)) { "a row AT the cutoff was pruned" }
    }

    private fun pointer(
        n: Int,
        contentType: String = "image/jpeg",
        durationMs: Long? = null,
        viewOnce: Boolean = false,
    ) = AttachmentPointer(
        attachmentId = "att-$n",
        key = ByteArray(32) { (it + n).toByte() },
        nonce = ByteArray(12) { (it * n).toByte() },
        digest = ByteArray(32) { (n - it).toByte() },
        size = 1_000L + n,
        contentType = contentType,
        fileName = if (contentType.startsWith("image/")) null else "file $n.pdf",
        durationMs = durationMs,
        viewOnce = viewOnce,
        width = if (contentType.startsWith("image/")) 640 else null,
        height = if (contentType.startsWith("image/")) 480 else null,
    )

    private fun attachmentRow(
        conversationId: String,
        sentAt: Long,
        kind: MessageKind,
        vararg attachments: StoredAttachment,
    ) = MessageRow(
        id = "att-$sentAt",
        conversationId = conversationId,
        senderAci = PEER,
        sentAt = sentAt,
        receivedAt = sentAt + 1,
        body = if (kind == MessageKind.Voice) "3000" else null,
        status = MessageStatus.Delivered,
        kind = kind,
        attachments = attachments.toList(),
    )

    @Test
    open fun attachmentsArePersistedWithTheirRowInPointerOrder() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row =
            attachmentRow(
                conversation.id,
                T0,
                MessageKind.Attachment,
                StoredAttachment(0, pointer(1), AttachmentState.Pending),
                StoredAttachment(1, pointer(2, contentType = "application/pdf"), AttachmentState.Ready, "outbox-2"),
            )

        check(store.insertMessage(row, incoming = true)) { "insert refused an attachment row" }

        val read = store.message(row.id)
        check(read == row) { "stored ${row.attachments}, read back ${read?.attachments} (kind ${read?.kind})" }
        val listed = store.messages(conversation.id).single()
        check(listed.attachments == row.attachments) { "messages() read ${listed.attachments}" }
    }

    /**
     * The conversation screen reads [MessageStore.latestMessages] (MSGR-11.18-ANDROID), so the window must carry each
     * row's attachments and their state — without them a downloaded view-once photo is never openable.
     */
    @Test
    open fun latestMessagesCarriesEachRowsAttachments() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val viewOnce =
            attachmentRow(
                conversation.id,
                T0 + 2,
                MessageKind.ViewOnce,
                StoredAttachment(0, pointer(1, viewOnce = true), AttachmentState.Ready),
            )
        store.insertMessage(outgoing(conversation.id, T0 + 1), incoming = false)
        store.insertMessage(viewOnce, incoming = true)

        val window = store.latestMessages(conversation.id, 2)
        val read = window.single { it.id == viewOnce.id }

        check(read.attachments == viewOnce.attachments) { "latestMessages read ${read.attachments}" }
        check(read.attachments.single().state == AttachmentState.Ready) { "state ${read.attachments.map { it.state }}" }
        check(window.single { it.id != viewOnce.id }.attachments.isEmpty()) { "a text row gained attachments" }
    }

    @Test
    open fun setAttachmentStateMovesOneAttachmentAndPendingDownloadsFollows() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val pending =
            attachmentRow(
                conversation.id,
                T0 + 2,
                MessageKind.Attachment,
                StoredAttachment(0, pointer(1), AttachmentState.Pending),
                StoredAttachment(1, pointer(2), AttachmentState.Pending),
            )
        val ready = attachmentRow(conversation.id, T0 + 1, MessageKind.Attachment, StoredAttachment(0, pointer(3), AttachmentState.Ready))
        store.insertMessage(pending, incoming = true)
        store.insertMessage(ready, incoming = true)
        store.insertMessage(incoming(conversation.id, T0 + 3), incoming = true)

        check(store.pendingDownloads().map { it.id } == listOf(pending.id)) { "pending: ${store.pendingDownloads()}" }
        check(store.setAttachmentState(pending.id, 0, AttachmentState.Ready)) { "setAttachmentState refused index 0" }
        check(store.pendingDownloads().map { it.id } == listOf(pending.id)) { "index 1 is still pending" }
        check(store.setAttachmentState(pending.id, 1, AttachmentState.Failed)) { "setAttachmentState refused index 1" }

        val states = store.message(pending.id)?.attachments?.map { it.state }
        check(states == listOf(AttachmentState.Ready, AttachmentState.Failed)) { "states are $states" }
        check(store.pendingDownloads().isEmpty()) { "still pending: ${store.pendingDownloads()}" }
        check(!store.setAttachmentState(pending.id, 7, AttachmentState.Ready)) { "an unknown index was accepted" }
        check(!store.setAttachmentState("nope", 0, AttachmentState.Ready)) { "an unknown message was accepted" }
    }

    @Test
    open fun attachmentRowsSetTheirOwnPreviews() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val voice = pointer(1, contentType = "audio/mp4", durationMs = 3_000)
        store.insertMessage(
            attachmentRow(conversation.id, T0 + 1, MessageKind.Voice, StoredAttachment(0, voice, AttachmentState.Pending)),
            incoming = true,
        )
        val afterVoice = checkNotNull(store.conversation(conversation.id))
        check(afterVoice.previewKind == PreviewKind.Voice.sql) { "voice preview kind ${afterVoice.previewKind}" }
        check(afterVoice.previewMeta == "{\"durationMs\":3000}") { "voice preview meta ${afterVoice.previewMeta}" }

        val viewOnce = pointer(2, viewOnce = true)
        store.insertMessage(
            attachmentRow(conversation.id, T0 + 2, MessageKind.ViewOnce, StoredAttachment(0, viewOnce, AttachmentState.Pending)),
            incoming = true,
        )
        val afterViewOnce = checkNotNull(store.conversation(conversation.id))
        check(afterViewOnce.previewText == "Photo" && afterViewOnce.previewMeta == null) {
            "view-once preview '${afterViewOnce.previewText}' meta ${afterViewOnce.previewMeta}"
        }

        store.insertMessage(
            attachmentRow(
                conversation.id,
                T0 + 3,
                MessageKind.Attachment,
                StoredAttachment(0, pointer(3), AttachmentState.Pending),
                StoredAttachment(1, pointer(4), AttachmentState.Pending),
            ),
            incoming = true,
        )
        val afterPhotos = checkNotNull(store.conversation(conversation.id))
        check(afterPhotos.previewKind == PreviewKind.Photos.sql) { "photos preview kind ${afterPhotos.previewKind}" }
        // MSGR-18.4-ANDROID: the sender is the conversation's title, which for an unknown account is "Unknown".
        check(afterPhotos.previewMeta == "{\"sender\":\"${ContactTitle.UNKNOWN}\",\"count\":2}") {
            "photos preview meta ${afterPhotos.previewMeta}"
        }
        check(afterPhotos.unreadCount == 3) { "unread count ${afterPhotos.unreadCount}" }
    }

    /**
     * MSGR-8.2-ANDROID: a call system row keeps its kind and record body, sets the missed_call / ended_call preview,
     * counts as unread only when missed, and — carrying no status — is never named by a read receipt.
     */
    @Test
    open fun callRowsSetTheirOwnPreviewsAndAreNeverRead() {
        val store = newStore()
        val missedRecord = CallRecord(CallOutcome.Missed, true)
        val missed =
            checkNotNull(CallRecord.store(store, PEER, SELF, outgoing = false, missedRecord, T0, T0 + 60_000)) {
                "the missed call was refused"
            }
        val conversation = checkNotNull(store.conversation(missed.conversationId))

        val stored = store.message(missed.id)
        check(stored?.kind == MessageKind.Call) { "missed row kind ${stored?.kind}" }
        val record = CallRecord.fromBody(stored?.body)
        check(record == CallRecord(CallOutcome.Missed, true)) { "missed body ${stored?.body}" }
        check(conversation.previewKind == PreviewKind.MissedCall.sql) { "missed preview ${conversation.previewKind}" }
        check(conversation.previewMeta == "{\"video\":true}") { "missed preview meta ${conversation.previewMeta}" }
        check(conversation.unreadCount == 1) { "unread after a missed call ${conversation.unreadCount}" }

        val read = store.markIncomingRead(conversation.id, PEER, T0 + 70_000)
        check(read.isEmpty()) { "a call row was named by a read receipt: $read" }

        val ended = CallRecord(CallOutcome.Ended, false, 65_000)
        CallRecord.store(store, PEER, SELF, outgoing = true, ended, T0 + 80_000, T0 + 146_000)
        val after = checkNotNull(store.conversation(conversation.id))
        check(after.previewKind == PreviewKind.EndedCall.sql) { "ended preview ${after.previewKind}" }
        check(after.previewMeta == "{\"durationMs\":65000}") { "ended preview meta ${after.previewMeta}" }
        check(after.unreadCount == 0) { "unread after an ended call ${after.unreadCount}" }
        check(store.messages(conversation.id).map { it.kind } == listOf(MessageKind.Call, MessageKind.Call)) {
            "rows ${store.messages(conversation.id).map { it.kind }}"
        }
    }

    /**
     * MSGR-8.7-ANDROID: one call is one history record. A second store of the same callId — a repeated hangup, a
     * second terminal callback, or the same record stored again after a process restart, when the runtime's in-memory
     * guard is gone and startedAt fell back to the clock — is refused, so the conversation and the Calls tab hold one
     * row. A different call at the same moment is still stored.
     */
    @Test
    open fun aCallIdIsStoredOnceWhateverItsTerminalCallbacks() {
        val store = newStore()
        val record = CallRecord(CallOutcome.Ended, video = true, durationMs = 42_000, callId = CALL_ID)
        val first = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0, T0 + 50_000)
        val again = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0, T0 + 50_001)
        val afterRestart = CallRecord.store(store, PEER, SELF, outgoing = true, record, T0 + 50_002, T0 + 50_002)

        check(first != null) { "the first store was refused" }
        check(again == null && afterRestart == null) { "a repeat was stored: again=$again restart=$afterRestart" }
        val calls = store.callHistory(10)
        check(calls.map { it.message.id } == listOf(first.id)) { "call rows ${calls.map { it.message.id }}" }
        check(CallRecord.fromBody(calls.single().message.body) == record) { "body ${calls.single().message.body}" }

        val other = CallRecord(CallOutcome.Missed, video = false, callId = OTHER_CALL_ID)
        check(CallRecord.store(store, OTHER, SELF, outgoing = false, other, T0, T0 + 1) != null) {
            "another call at the same moment was refused"
        }
        check(store.callHistory(10).size == 2) { "call rows ${store.callHistory(10).map { it.message.id }}" }
    }

    /**
     * MSGR-11.45-ANDROID: an incoming call's callId is the remote caller's choice, so the dedup is per peer. The same
     * callId from another peer — reused or guessed — is that peer's own record, never a refused duplicate of this one.
     */
    @Test
    open fun aCallIdIsDedupedPerPeerNotAcrossPeers() {
        val store = newStore()
        val record = CallRecord(CallOutcome.Missed, video = false, callId = CALL_ID)
        val fromPeer = CallRecord.store(store, PEER, SELF, outgoing = false, record, T0, T0 + 1)
        val fromOther = CallRecord.store(store, OTHER, SELF, outgoing = false, record, T0, T0 + 1)

        check(fromPeer != null && fromOther != null) { "a peer's call was refused: peer=$fromPeer other=$fromOther" }
        check(fromPeer.id != fromOther.id) { "both peers' rows have id ${fromPeer.id}" }
        val peers = store.callHistory(10).map { it.conversation.peerAci }.toSet()
        check(peers == setOf(PEER, OTHER)) { "history peers $peers" }
        check(CallRecord.store(store, OTHER, SELF, outgoing = false, record, T0 + 5, T0 + 6) == null) {
            "the other peer's repeat of $CALL_ID was stored again"
        }
    }

    /**
     * MSGR-8.7-ANDROID: the Calls tab's history is every call row of every conversation, newest first (the later insert
     * first at an equal sentAt), each with its conversation — and nothing but call rows. A limit keeps the newest.
     */
    @Test
    open fun callHistoryIsEveryCallRowNewestFirstWithItsConversation() {
        val store = newStore()
        val mara = store.directConversation(PEER, T0)
        val other = store.directConversation(OTHER, T0)
        store.insertMessage(incoming(mara.id, T0 + 5), incoming = true)
        val oldest = CallRecord(CallOutcome.Missed, video = false, callId = "c1")
        val middle = CallRecord(CallOutcome.Ended, video = true, durationMs = 65_000, callId = "c2")
        val tieFirst = CallRecord(CallOutcome.Declined, video = false, callId = "c3")
        val tieSecond = CallRecord(CallOutcome.Unanswered, video = true, callId = "c4")
        CallRecord.store(store, PEER, SELF, outgoing = false, oldest, T0 + 10, T0 + 20)
        CallRecord.store(store, OTHER, SELF, outgoing = true, middle, T0 + 30, T0 + 100)
        CallRecord.store(store, PEER, SELF, outgoing = false, tieFirst, T0 + 40, T0 + 41)
        CallRecord.store(store, OTHER, SELF, outgoing = true, tieSecond, T0 + 40, T0 + 42)

        val history = store.callHistory(10)
        val ids = history.map { CallRecord.fromBody(it.message.body)?.callId }
        check(ids == listOf("c4", "c3", "c2", "c1")) { "history order $ids" }
        check(history.all { it.message.kind == MessageKind.Call }) { "kinds ${history.map { it.message.kind }}" }
        val conversations = history.map { it.conversation.id }
        check(conversations == listOf(other.id, mara.id, other.id, mara.id)) { "conversations $conversations" }
        check(history[1].conversation.peerAci == PEER) { "peer ${history[1].conversation.peerAci}" }
        val newestTwo = store.callHistory(2).map { CallRecord.fromBody(it.message.body)?.callId }
        check(newestTwo == listOf("c4", "c3")) { "limited history $newestTwo" }
    }

    /** MSGR-8.7-ANDROID: no call rows, no history — whatever else the store holds. */
    @Test
    open fun callHistoryIsEmptyWithoutCallRows() {
        val store = newStore()
        check(store.callHistory(10).isEmpty()) { "empty store history ${store.callHistory(10)}" }
        val conversation = store.directConversation(PEER, T0)
        store.insertMessage(incoming(conversation.id, T0 + 1), incoming = true)
        store.insertMessage(outgoing(conversation.id, T0 + 2), incoming = false)
        check(store.callHistory(10).isEmpty()) { "history without call rows ${store.callHistory(10)}" }
    }

    /**
     * MSGR-8.7-ANDROID: a declined incoming call and an unanswered outgoing one are recorded with their own wording as
     * the chat-list preview text, and neither counts as unread — only a missed incoming call does.
     */
    @Test
    open fun declinedAndUnansweredCallsAreNeverUnread() {
        val store = newStore()
        val declined = CallRecord(CallOutcome.Declined, video = false, callId = "d1")
        val row = checkNotNull(CallRecord.store(store, PEER, SELF, outgoing = false, declined, T0, T0 + 1))
        val afterDeclined = checkNotNull(store.conversation(row.conversationId))
        check(afterDeclined.unreadCount == 0) { "unread after a declined call ${afterDeclined.unreadCount}" }
        check(afterDeclined.previewText == "Declined voice call") { "declined preview ${afterDeclined.previewText}" }

        val unanswered = CallRecord(CallOutcome.Unanswered, video = true, callId = "u1")
        CallRecord.store(store, PEER, SELF, outgoing = true, unanswered, T0 + 10, T0 + 70_010)
        val after = checkNotNull(store.conversation(row.conversationId))
        check(after.unreadCount == 0) { "unread after an unanswered call ${after.unreadCount}" }
        check(after.previewKind == PreviewKind.Text.sql) { "unanswered preview kind ${after.previewKind}" }
        check(after.previewText == "Unanswered video call") { "unanswered preview ${after.previewText}" }
    }

    private companion object {
        const val CALL_ID = "5c1f7a0e-2b3d-4e5f-8a9b-0c1d2e3f4a5b"
        const val OTHER_CALL_ID = "9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b"
        const val GUID = "0f9c3a52-6b1e-4d7a-9e2f-1a2b3c4d5e6f"
        const val OTHER_GUID = "7d1e2f30-4a5b-4c6d-8e7f-90a1b2c3d4e5"
        const val T0 = 1_700_000_000_000L
        const val WEEK_SECONDS = 604_800
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
    }
}
