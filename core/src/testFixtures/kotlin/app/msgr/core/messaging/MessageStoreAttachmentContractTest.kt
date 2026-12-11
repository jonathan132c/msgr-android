package app.msgr.core.messaging

import app.msgr.core.chatlist.PreviewKind
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.profile.ContactTitle
import org.junit.jupiter.api.Test

/**
 * The attachment-row half of the message-store CONTRACT (MSGR-5.4-ANDROID, MSGR-11.18-ANDROID), split out of
 * MessageStoreContractTest.kt for the file-size cap. [MessageStoreContractTest] extends it, so the in-memory and
 * SQLCipher subclasses inherit these methods unchanged; the same rules apply: `open` camelCase methods, plain `check`s
 * carrying the actual values, and a JUnit 4 subclass must re-annotate every NEW method here.
 */
abstract class MessageStoreAttachmentContractTest : MessageStoreCallContractTest() {
    private fun outgoing(
        conversationId: String,
        sentAt: Long,
    ) = MessageRow(
        id = "out-$sentAt",
        conversationId = conversationId,
        senderAci = SELF,
        sentAt = sentAt,
        body = "out $sentAt",
        status = MessageStatus.Sending,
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

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
