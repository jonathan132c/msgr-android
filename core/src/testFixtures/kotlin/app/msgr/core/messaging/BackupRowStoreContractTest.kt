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
