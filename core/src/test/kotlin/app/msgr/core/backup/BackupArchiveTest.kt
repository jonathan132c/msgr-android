package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

/** The secure-backup archive (MSGR-9.2-ANDROID): what it holds, its record shapes, and the sealed round trip. */
class BackupArchiveTest {
    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it * 7).toByte() }).derive()
    private val archive = BackupArchive()

    /** One timer under a day, one view-once row and ten ordinary messages (one quoting, one with a photo). */
    private fun seeded(): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(
            ConversationRow(
                id = CONVERSATION,
                kind = ConversationKind.Direct,
                peerAci = PEER,
                title = "Ana",
                pinned = true,
                expireTimerSeconds = 0,
            ),
        )
        repeat(ORDINARY) { i ->
            val outgoing = i % 2 == 0
            val photo = listOf(StoredAttachment(0, pointer("photo-1"), AttachmentState.Ready))
            val row =
                MessageRow(
                    id = "m$i",
                    conversationId = CONVERSATION,
                    senderAci = if (outgoing) SELF else PEER,
                    sentAt = T0 + i,
                    body = "$BODY_PREFIX $i",
                    status = if (outgoing) MessageStatus.Sent else MessageStatus.Read,
                    quote = if (i == 3) Quote(T0 + 2, SELF, "$BODY_PREFIX 2") else null,
                    kind = if (i == PHOTO_INDEX) MessageKind.Attachment else MessageKind.Text,
                    attachments = if (i == PHOTO_INDEX) photo else emptyList(),
                )
            check(store.insertMessage(row, incoming = !outgoing))
        }
        val hourTimer =
            ExpiryRules.outgoing(MessageRow("timer", CONVERSATION, SELF, T0 + 100, body = "$SECRET hour"), HOUR_SECONDS)
        check(hourTimer.backupExcluded) { "a one-hour timer is not backup_excluded" }
        check(store.insertMessage(hourTimer.copy(status = MessageStatus.Sent), incoming = false))
        val viewOnce =
            MessageRow(
                "once",
                CONVERSATION,
                PEER,
                T0 + 101,
                status = MessageStatus.Read,
                kind = MessageKind.ViewOnce,
                attachments = listOf(StoredAttachment(0, pointer("once-1", viewOnce = true), AttachmentState.Pending)),
            )
        check(store.insertMessage(viewOnce, incoming = true))
        store.putReaction("m1", SELF, "👍")
        store.putPin(CONVERSATION, "m4", T0 + 200)
        return store
    }

    @Test
    fun `the archive holds exactly the ten ordinary messages, every line in a contract shape and no settings`() {
        val store = seeded()

        val records = archive.records(store, T0 + 500, BackupTier.Free)
        val lines = gunzipLines(archive.encode(records))

        val messages = records.filterIsInstance<BackupRecord.Message>()
        assertEquals(ORDINARY, messages.size, "archived messages ${messages.map { it.timestamp }}")
        assertTrue(messages.none { it.body.orEmpty().contains(SECRET) }, "the one-hour message was archived")
        assertTrue(messages.none { it.timestamp == T0 + 101 }, "the view-once message was archived")
        val header = Json.parseToJsonElement(lines.first()).jsonObject
        assertEquals(setOf("v", "createdAt", "tier"), header.keys, "header keys ${header.keys}")
        lines.drop(1).forEach { line ->
            val json = Json.parseToJsonElement(line).jsonObject
            val type = json["t"].toString().trim('"')
            val allowed = SHAPES[type]
            assertNotNull(allowed, "a record of type $type: $line")
            assertTrue(allowed.orEmpty().containsAll(json.keys), "$type carries ${json.keys - allowed.orEmpty()}")
            val required = REQUIRED.getValue(type)
            assertTrue(json.keys.containsAll(required), "$type lacks ${required - json.keys}")
        }
        assertTrue(lines.none { it.contains("setting", ignoreCase = true) }, "a settings record was archived")
        assertEquals(1, records.count { it is BackupRecord.Reaction }, "reactions")
        assertEquals(1, records.count { it is BackupRecord.Pin }, "pins")
        assertTrue(lines.all { BackupRecords.read(it) != null }, "a written line does not read back")
    }

    @Test
    fun `sealing then opening and importing into an empty store reproduces messages and conversations row for row`() {
        val store = seeded()
        val sealed = ByteArrayOutputStream()
        val plaintext = archive.encode(archive.records(store, T0 + 500, BackupTier.Free))
        val length = archive.seal(plaintext, keys.archiveKey, sealed)
        val bytes = sealed.toByteArray()

        val plain = archive.open(length, { ByteArrayInputStream(bytes) }, keys.archiveKey)
        val records = archive.decode(checkNotNull(plain) { "the archive did not open" })
        val batch = archive.toImport(checkNotNull(records) { "the archive did not parse" })
        val restored = InMemoryMessageStore()
        val imported = restored.importBackup(checkNotNull(batch) { "the archive did not map to rows" })

        assertTrue(imported, "importBackup refused the empty store")
        assertEquals(bytes.size.toLong(), length, "seal reported $length for ${bytes.size} bytes")
        val original = store.allConversations().single()
        val copy = restored.allConversations().single()
        assertEquals(conversationFields(original), conversationFields(copy), "conversation")
        assertEquals(0, copy.unreadCount, "a restored conversation is unread")
        assertEquals("$BODY_PREFIX ${ORDINARY - 1}", copy.previewText, "preview ${copy.previewText}")
        val expected = store.messages(CONVERSATION).filter { BackupArchive.isArchived(it) }.map(::messageFields)
        assertEquals(expected, restored.messages(CONVERSATION).map(::messageFields), "messages")
        val photo = restored.messages(CONVERSATION).single { it.kind == MessageKind.Attachment }
        assertEquals(AttachmentState.Pending, photo.attachments.single().state, "a restored attachment's state")
        val reacted = restored.messages(CONVERSATION).single { it.sentAt == T0 + 1 }
        assertEquals("👍", restored.reactions(listOf(reacted.id))[reacted.id]?.single()?.emoji, "the reaction")
        val pinned = restored.messages(CONVERSATION).single { it.sentAt == T0 + 4 }
        assertEquals(listOf(pinned.id), restored.pins(CONVERSATION).map { it.messageId }, "the pin")
    }

    @Test
    fun `the sealed object contains no message body and opens under no other key`() {
        val store = seeded()
        val sealed = ByteArrayOutputStream()
        val length = archive.seal(archive.encode(archive.records(store, T0, BackupTier.Free)), keys.archiveKey, sealed)
        val bytes = sealed.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        val other = RecoveryKey.generate().derive().archiveKey

        assertFalse(text.contains(BODY_PREFIX), "a message body is readable in the sealed archive")
        assertFalse(text.contains("Ana"), "a conversation title is readable in the sealed archive")
        assertNull(archive.open(length, { ByteArrayInputStream(bytes) }, other), "the archive opened under another key")
        val flipped = bytes.copyOf().also { it[bytes.size / 2] = (it[bytes.size / 2].toInt() xor 1).toByte() }
        assertNull(archive.open(length, { ByteArrayInputStream(flipped) }, keys.archiveKey), "a flipped bit opened")
    }

    @Test
    fun `an archive whose header is not first or whose line is unreadable is refused`() {
        val good = BackupRecords.write(BackupRecord.Header(T0, BackupTier.Free))
        val message = """{"t":"message","conversationId":"c","senderAci":"$PEER","timestamp":1,"status":"read"}"""

        assertNull(archive.decode(gzip(listOf(message, good))), "a header-last archive parsed")
        assertNull(archive.decode(gzip(listOf(good, """{"t":"message"}"""))), "an incomplete message parsed")
        assertNull(archive.decode(gzip(listOf(good, """{"t":"setting","key":"x"}"""))), "an unknown record parsed")
        val orphan = archive.decode(gzip(listOf(good, message)))
        assertNull(archive.toImport(checkNotNull(orphan)), "a message naming no archived conversation mapped")
    }

    private fun pointer(
        id: String,
        viewOnce: Boolean = false,
    ) = AttachmentPointer(
        attachmentId = id,
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = 1_000,
        contentType = "image/jpeg",
        viewOnce = viewOnce,
        width = 4,
        height = 3,
    )

    private fun conversationFields(row: ConversationRow) = listOf(
        row.id,
        row.kind,
        row.peerAci,
        row.title,
        row.pinned,
        row.muted,
        row.expireTimerSeconds,
    )

    private fun messageFields(row: MessageRow) = listOf(
        row.conversationId,
        row.senderAci,
        row.sentAt,
        row.body,
        row.quote,
        row.status,
        row.kind,
        row.expireTimerSeconds,
        row.attachments.map { it.index to it.pointer },
    )

    private fun gunzipLines(bytes: ByteArray): List<String> {
        val lines = GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader().readLines()
        return lines.filter { it.isNotEmpty() }
    }

    private fun gzip(lines: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { it.write(lines.joinToString("\n").toByteArray()) }
        return out.toByteArray()
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val ORDINARY = 10
        const val PHOTO_INDEX = 6
        const val HOUR_SECONDS = 3_600
        const val CONVERSATION = "conv-ana"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val BODY_PREFIX = "plaintext-body-marker"
        const val SECRET = "short-lived"

        val SHAPES =
            mapOf(
                "conversation" to
                    setOf("t", "id", "kind", "peerAci", "groupId", "title", "pinned", "muted", "timerSeconds"),
                "message" to
                    setOf(
                        "t",
                        "conversationId",
                        "senderAci",
                        "timestamp",
                        "body",
                        "quote",
                        "status",
                        "expireTimerSeconds",
                        "attachments",
                    ),
                "reaction" to
                    setOf("t", "conversationId", "targetTimestamp", "targetAuthorAci", "authorAci", "emoji"),
                "pin" to setOf("t", "conversationId", "targetTimestamp", "targetAuthorAci"),
            )
        val REQUIRED =
            mapOf(
                "conversation" to setOf("t", "id", "kind", "title", "pinned", "muted", "timerSeconds"),
                "message" to setOf("t", "conversationId", "senderAci", "timestamp", "status"),
                "reaction" to
                    setOf("t", "conversationId", "targetTimestamp", "targetAuthorAci", "authorAci", "emoji"),
                "pin" to setOf("t", "conversationId", "targetTimestamp", "targetAuthorAci"),
            )
    }
}
