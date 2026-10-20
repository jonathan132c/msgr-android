package app.msgr.core.messaging

import app.msgr.core.content.AttachmentPointer
import org.junit.jupiter.api.Test

/**
 * The link-preview half of the message-store CONTRACT (MSGR-5.12-ANDROID): a text's [StoredLinkPreview] is stored with
 * its row and comes back on EVERY read the app and the rules use; its thumbnail is an ordinary attachment of the row,
 * so it is Pending until downloaded and the expiry job deletes its file before the rows; deleting the message takes
 * the preview with it. :core runs it against [InMemoryMessageStore]; :app's androidTest runs the SAME methods against
 * MessageDao over SQLCipher from a JUnit 4 subclass that re-annotates each override (shaped like
 * MessageStoreContractTest: `open` camelCase methods, plain `check`s carrying the actual values).
 */
abstract class LinkPreviewStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): MessageStore

    private fun previewed(
        conversationId: String,
        sentAt: Long,
        imageState: AttachmentState = AttachmentState.Pending,
        expireAt: Long? = null,
    ): MessageRow = MessageRow(
        id = "preview-$sentAt",
        conversationId = conversationId,
        senderAci = PEER,
        sentAt = sentAt,
        receivedAt = sentAt + 1,
        body = "Agenda: $URL",
        status = MessageStatus.Delivered,
        expireAt = expireAt,
        attachments = listOf(StoredAttachment(0, THUMB, imageState)),
        linkPreview = StoredLinkPreview(URL, "Tenants meeting agenda", "Items for Thursday", 0),
        expireTimerSeconds = if (expireAt != null) TIMER_SECONDS else 0,
    )

    @Test
    open fun aPreviewRoundTripsWithItsRowOnEveryRead() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row = previewed(conversation.id, T0)
        val plain = row.copy(id = "plain", sentAt = T0 + 1, attachments = emptyList(), linkPreview = null)

        check(store.insertMessage(row, incoming = true)) { "insert refused a previewed row" }
        check(store.insertMessage(plain, incoming = true)) { "insert refused a plain row" }

        val reads =
            mapOf(
                "message" to store.message(row.id),
                "messages" to store.messages(conversation.id).firstOrNull { it.id == row.id },
                "latestMessages" to store.latestMessages(conversation.id, 2).firstOrNull { it.id == row.id },
                "olderMessages" to store.olderMessages(conversation.id, 1, 1).firstOrNull { it.id == row.id },
                "messagesPage" to store.messagesPage(conversation.id, null, 10).firstOrNull { it.id == row.id },
                "findMessage" to store.findMessage(conversation.id, PEER, T0),
                "pendingDownloads" to store.pendingDownloads().firstOrNull { it.id == row.id },
            )
        reads.forEach { (read, found) ->
            check(found?.linkPreview == row.linkPreview) { "$read read preview ${found?.linkPreview}" }
            check(found?.attachments == row.attachments) { "$read read attachments ${found?.attachments}" }
        }
        val plainRead = store.message(plain.id)
        check(plainRead?.linkPreview == null) { "a plain text gained ${plainRead?.linkPreview}" }
    }

    /** The thumbnail is downloaded like any attachment: its state moves on the row and pendingDownloads follows it. */
    @Test
    open fun aPreviewThumbnailFollowsTheAttachmentLifecycle() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row = previewed(conversation.id, T0)
        store.insertMessage(row, incoming = true)

        check(store.pendingDownloads().map { it.id } == listOf(row.id)) { "pending ${store.pendingDownloads()}" }
        check(store.setAttachmentState(row.id, 0, AttachmentState.Ready)) { "the thumbnail's state did not move" }

        val read = store.message(row.id)
        check(read?.attachments?.single()?.state == AttachmentState.Ready) { "state ${read?.attachments}" }
        check(read?.linkPreview == row.linkPreview) { "the preview changed with its image: ${read?.linkPreview}" }
        check(store.pendingDownloads().isEmpty()) { "still pending ${store.pendingDownloads()}" }
    }

    /**
     * Timer expiry: the expiry job hands the row WITH its thumbnail to deleteFiles before deleting rows, and afterwards
     * neither the message, its preview nor its thumbnail row is anywhere — so the next message never inherits it.
     */
    @Test
    open fun expiryDeletesThePreviewsThumbnailFileThenItsRows() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row = previewed(conversation.id, T0, AttachmentState.Ready, expireAt = T0 + 1_000)
        store.insertMessage(row, incoming = true)
        val deletedFiles = mutableListOf<Pair<String, List<Int>>>()
        val worker =
            ExpiryWorker(store, SELF, { T0 + 1_000 }, deleteFiles = { expired ->
                // Files go first: the row (and its preview) must still be in the store at this point.
                check(store.message(expired.id)?.linkPreview != null) { "the row went before its files" }
                deletedFiles += expired.id to expired.attachments.map { it.index }
            })

        worker.runOnce()

        check(deletedFiles == listOf(row.id to listOf(0))) { "files deleted for $deletedFiles" }
        check(store.message(row.id) == null) { "the expired row survived" }
        check(store.messages(conversation.id).isEmpty()) { "rows left ${store.messages(conversation.id)}" }
        check(store.pendingDownloads().isEmpty()) { "a thumbnail is still pending ${store.pendingDownloads()}" }
    }

    /** Explicit deletion: deleteMessages takes the preview and its thumbnail row with the message. */
    @Test
    open fun deletingAMessageTakesItsPreviewWithIt() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        val row = previewed(conversation.id, T0)
        store.insertMessage(row, incoming = true)

        check(store.deleteMessages(listOf(row.id)) == 1) { "deleteMessages did not delete the row" }
        // A new row under the same id must not resurrect the old preview.
        val again = row.copy(sentAt = T0 + 5, attachments = emptyList(), linkPreview = null)
        check(store.insertMessage(again, incoming = true)) { "re-insert refused" }

        val read = store.message(row.id)
        check(read?.linkPreview == null) { "a deleted message's preview came back: ${read?.linkPreview}" }
        check(read?.attachments.isNullOrEmpty()) { "a deleted message's thumbnail came back: ${read?.attachments}" }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val TIMER_SECONDS = 1
        const val URL = "https://example.com/agenda"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        val THUMB =
            AttachmentPointer(
                attachmentId = "thumb-1",
                key = ByteArray(32) { 1 },
                nonce = ByteArray(12) { 2 },
                digest = ByteArray(32) { 3 },
                size = 18_432,
                contentType = AttachmentPointer.JPEG_CONTENT_TYPE,
                width = 600,
                height = 315,
            )
    }
}
