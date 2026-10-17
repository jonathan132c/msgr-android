package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import org.junit.jupiter.api.Test

/**
 * The [BackupRowStore] CONTRACT (MSGR-9.2-ANDROID): the bulk reads, the one restore write and backup_media, as any
 * [MessageStore] must keep them. Shaped like [MessageActionStoreContractTest] — :core runs it against
 * [InMemoryMessageStore], :app's androidTest against MessageDao over SQLCipher from a JUnit 4 subclass that
 * re-annotates every override (camelCase `open` methods, plain `check`s carrying the actual values).
 */
abstract class BackupRowStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): MessageStore

    private fun batch(): BackupImport {
        val direct =
            ConversationRow(
                id = "c-direct",
                kind = ConversationKind.Direct,
                peerAci = PEER,
                title = "Ana",
                pinned = true,
                muted = false,
                previewKind = "text",
                previewText = "second",
                lastMessageAt = T0 + 1,
                expireTimerSeconds = DAY_SECONDS,
            )
        val group = ConversationRow(id = "c-group", kind = ConversationKind.Group, title = "Team", muted = true)
        val pointer =
            AttachmentPointer(
                attachmentId = "att-1",
                key = ByteArray(KEY_BYTES) { 1 },
                nonce = ByteArray(NONCE_BYTES) { 2 },
                digest = ByteArray(KEY_BYTES) { 3 },
                size = 10,
                contentType = "image/jpeg",
            )
        val first = MessageRow("m1", direct.id, PEER, T0, body = "first", status = MessageStatus.Read)
        val second =
            MessageRow(
                "m2",
                direct.id,
                SELF,
                T0 + 1,
                body = "second",
                status = MessageStatus.Delivered,
                quote = Quote(T0, PEER, "first"),
                expireTimerSeconds = DAY_SECONDS,
                expireAt = T0 + 1 + DAY_SECONDS * MILLIS,
            )
        val photo =
            MessageRow(
                "m3",
                group.id,
                PEER,
                T0 + 2,
                status = MessageStatus.Read,
                kind = MessageKind.Attachment,
                attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Pending)),
            )
        return BackupImport(
            conversations = listOf(direct, group),
            messages = listOf(first, second, photo),
            reactions = listOf(StoredReaction("m1", SELF, "👍")),
            pins = listOf(StoredPin(direct.id, "m2", T0 + 5)),
        )
    }

    @Test
    open fun importBackupWritesEveryRowAsGivenAndAllConversationsReadsThemInOrder() {
        val store = newStore()
        val batch = batch()

        val imported = store.importBackup(batch)

        check(imported) { "importBackup refused an empty store" }
        val conversations = store.allConversations()
        check(conversations.map { it.id } == listOf("c-direct", "c-group")) { "order ${conversations.map { it.id }}" }
        val direct = conversations.first()
        check(direct.title == "Ana" && direct.pinned && direct.peerAci == PEER) { "direct imported as $direct" }
        check(direct.expireTimerSeconds == DAY_SECONDS) { "timer ${direct.expireTimerSeconds}" }
        check(direct.unreadCount == 0 && direct.previewText == "second") {
            "unread=${direct.unreadCount} preview=${direct.previewText}"
        }
        check(direct.lastMessageAt == T0 + 1) { "last_message_at ${direct.lastMessageAt}" }
        val group = conversations.last()
        check(group.kind == ConversationKind.Group && group.muted) { "group kind=${group.kind} muted=${group.muted}" }
        val messages = store.messages("c-direct")
        check(messages.map { it.id } == listOf("m1", "m2")) { "messages ${messages.map { it.id }}" }
        val second = messages.last()
        check(second.quote == Quote(T0, PEER, "first")) { "quote ${second.quote}" }
        check(second.expireAt == T0 + 1 + DAY_SECONDS * MILLIS && second.expireTimerSeconds == DAY_SECONDS) {
            "expireAt=${second.expireAt} timer=${second.expireTimerSeconds}"
        }
        val photo = store.messages("c-group").single()
        check(photo.attachments.single().state == AttachmentState.Pending) { "attachments ${photo.attachments}" }
        check(photo.attachments.single().pointer == batch.messages.last().attachments.single().pointer) {
            "the pointer did not survive"
        }
        val reactions = store.reactions(listOf("m1"))
        check(reactions["m1"]?.single()?.emoji == "👍") { "reactions $reactions" }
        check(store.pins("c-direct").map { it.messageId } == listOf("m2")) { "pins ${store.pins("c-direct")}" }
    }

    @Test
    open fun importBackupRefusesAStoreThatAlreadyHoldsAConversation() {
        val store = newStore()
        val existing = store.directConversation(OTHER, T0)

        val imported = store.importBackup(batch())

        check(!imported) { "importBackup wrote into a non-empty store" }
        check(store.allConversations().map { it.id } == listOf(existing.id)) {
            "conversations after a refused import ${store.allConversations().map { it.id }}"
        }
        check(store.messages("c-direct").isEmpty()) { "a refused import wrote messages" }
    }

    @Test
    open fun importBackupStreamWritesNothingWhenTheFillRefusesOrThrows() {
        val store = newStore()
        val batch = batch()
        val partial: (BackupImportSink) -> Unit = { sink ->
            batch.conversations.forEach(sink::conversation)
            sink.message(batch.messages.first())
            sink.reaction(batch.reactions.single())
        }

        val refused = store.importBackupStream { sink -> partial(sink).let { false } }
        val thrown = runCatching { store.importBackupStream { sink -> partial(sink).let { error("cancelled") } } }
        val found = mutableListOf<String?>()
        val imported =
            store.importBackupStream { sink ->
                batch.conversations.forEach(sink::conversation)
                batch.messages.forEach(sink::message)
                found += sink.findMessage("c-direct", PEER, T0)?.id
                found += sink.findMessage("c-direct", PEER, T0 + 9)?.id
                true
            }

        check(!refused) { "a refused fill reported an import" }
        check(thrown.exceptionOrNull()?.message == "cancelled") { "the fill's throw did not propagate: $thrown" }
        check(imported) { "an empty store refused the import after two rolled-back fills" }
        check(found == listOf("m1", null)) { "findMessage inside the import $found" }
        check(store.allConversations().map { it.id } == listOf("c-direct", "c-group")) {
            "conversations after the rollbacks ${store.allConversations().map { it.id }}"
        }
        val reactions = store.reactions(listOf("m1"))
        check(reactions.isEmpty()) { "a rolled-back reaction survived $reactions" }
    }

    @Test
    open fun messagesPageReadsBoundedPagesInSentAtThenIdOrder() {
        val store = newStore()
        val conversation = store.directConversation(PEER, T0)
        // "a" and "b" share a timestamp (different senders, so neither is a duplicate): id breaks the tie.
        val seeded = listOf(Triple("b", PEER, T0 + 1), Triple("a", SELF, T0 + 1), Triple("c", PEER, T0))
        (seeded + listOf(Triple("d", PEER, T0 + 2), Triple("e", PEER, T0 + 3))).forEach { (id, sender, at) ->
            val row = MessageRow(id, conversation.id, sender, at, body = id, status = MessageStatus.Read)
            check(store.insertMessage(row, incoming = true)) { "insert $id" }
        }
        val other = store.directConversation(OTHER, T0)
        val elsewhere = MessageRow("x", other.id, OTHER, T0, body = "x", status = MessageStatus.Read)
        check(store.insertMessage(elsewhere, incoming = true)) { "insert x" }

        val pages = mutableListOf<List<String>>()
        var after: MessageCursor? = null
        do {
            val page = store.messagesPage(conversation.id, after, 2)
            pages += page.map { it.id }
            after = page.lastOrNull()?.takeIf { page.size == 2 }?.let { MessageCursor(it.sentAt, it.id) }
        } while (after != null)

        check(pages == listOf(listOf("c", "a"), listOf("b", "d"), listOf("e"))) { "pages $pages" }
    }

    @Test
    open fun archiveImportKeepsCreationOrderAndUpdatesPreviewsWithoutUnreadChanges() {
        val store = newStore()
        val first = ConversationRow("first", ConversationKind.Direct, peerAci = PEER, title = "Original")
        val second = ConversationRow("second", ConversationKind.Group, title = "Group")
        check(
            store.importBackupStream { sink ->
                sink.conversation(first)
                sink.conversation(second)
                sink.conversation(first.copy(title = "Updated"))
                check(sink.conversationCount() == 2)
                val message = MessageRow(
                    "first-message",
                    first.id,
                    PEER,
                    T0,
                    body = "first",
                    status = MessageStatus.Read,
                )
                check(sink.archiveMessage(message))
                check(sink.archiveMessage(message.copy(id = "tie", body = "tie")))
                check(sink.conversation(first.id)?.previewText == "first") { "equal timestamp replaced first preview" }
                check(sink.archiveMessage(message.copy(id = "new", sentAt = T0 + 1, body = "new")))
                check(sink.archiveMessage(message.copy(id = "old", sentAt = T0 - 1, body = "old")))
                true
            },
        )
        val page1 = store.conversationsPage(0, 1)
        val page2 = store.conversationsPage(page1.single().cursor, 1)
        check(page1.single().row.id == first.id && page2.single().row.id == second.id) { "duplicate changed order" }
        check(store.conversationsPage(page2.single().cursor, 1).isEmpty())
        val restored = checkNotNull(store.conversation(first.id))
        check(restored.title == "Updated" && restored.previewText == "new" && restored.lastMessageAt == T0 + 1)
        check(restored.unreadCount == 0) { "archive import incremented unread count" }
    }

    @Test
    open fun reactionsPageReadsEveryAuthorOnceWithBoundedPages() {
        val store = newStore()
        check(store.importBackup(batch()))
        val authors = listOf("") + (1..40).map { "author-%03d".format(it) }
        authors.reversed().forEach { store.putReaction("m1", it, "ok") }
        val expected = store.reactions(listOf("m1")).getValue("m1").map { it.authorAci }
        val actual = mutableListOf<String>()
        var after: String? = null
        do {
            val page = store.reactionsPage("m1", after, 1)
            check(page.size <= 1)
            actual += page.map { it.authorAci }
            after = page.lastOrNull()?.authorAci
        } while (page.isNotEmpty())
        check(actual == expected) { "reaction page skipped or repeated authors: $actual / $expected" }
    }

    @Test
    open fun mediaBackupsAreRecordedOnceAndCleared() {
        val store = newStore()

        val before = store.isMediaBackedUp("att-1")
        store.markMediaBackedUp("att-1", T0)
        store.markMediaBackedUp("att-1", T0 + 1)
        val after = store.isMediaBackedUp("att-1")
        val other = store.isMediaBackedUp("att-2")
        store.clearMediaBackups()
        val cleared = store.isMediaBackedUp("att-1")

        check(!before && after && !other) { "before=$before after=$after other=$other" }
        check(!cleared) { "clearMediaBackups left att-1" }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val OTHER = "00000000-0000-4000-8000-00000000000c"
        const val DAY_SECONDS = 86_400
        const val MILLIS = 1_000L
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
    }
}
