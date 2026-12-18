package app.msgr.core.backup

import app.msgr.core.chatlist.ChatListFormat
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

    /**
     * One conversation of quotes (MSGR-11.27-ANDROID): an eligible original and a quote of it, plus allowed messages
     * quoting a one-hour-timer original, a view-once original and an original no stored row holds (expired or
     * deleted) — each of those three quotes carrying [SECRET] text the archive must not hold.
     */
    private fun quoting(): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        val original = MessageRow("m-ok", CONVERSATION, PEER, T0, body = ELIGIBLE_TEXT, status = MessageStatus.Read)
        check(store.insertMessage(original, incoming = true))
        val timer =
            ExpiryRules.outgoing(MessageRow("timer", CONVERSATION, SELF, T0 + 1, body = "$SECRET hour"), HOUR_SECONDS)
        check(timer.backupExcluded) { "a one-hour timer is not backup_excluded" }
        check(store.insertMessage(timer.copy(status = MessageStatus.Sent), incoming = false))
        val once =
            MessageRow(
                "once",
                CONVERSATION,
                PEER,
                T0 + 2,
                status = MessageStatus.Read,
                kind = MessageKind.ViewOnce,
                attachments = listOf(StoredAttachment(0, pointer("once-1", viewOnce = true), AttachmentState.Pending)),
            )
        check(store.insertMessage(once, incoming = true))
        val quotes =
            mapOf(
                "q-timer" to Quote(T0 + 1, SELF, "$SECRET hour"),
                "q-once" to Quote(T0 + 2, PEER, "$SECRET once"),
                "q-gone" to Quote(GONE_AT, PEER, "$SECRET gone"),
                "q-ok" to Quote(T0, PEER, ELIGIBLE_TEXT),
            )
        quotes.entries.forEachIndexed { i, (id, quote) ->
            val row = MessageRow(id, CONVERSATION, SELF, T0 + 10 + i, body = "reply $i", quote = quote)
            check(store.insertMessage(row.copy(status = MessageStatus.Sent), incoming = false))
        }
        return store
    }

    @Test
    fun `a quote of a timer, view-once or vanished original archives its reference with empty text`() {
        val store = quoting()

        val lines = gunzipLines(archive.encode(archive.records(store, T0 + 500, BackupTier.Free)))

        assertTrue(lines.none { it.contains(SECRET) }, "excluded quote text archived: ${lines.filter { SECRET in it }}")
        val json = lines.drop(1).map { Json.parseToJsonElement(it).jsonObject }
        val messages = json.filter { it["t"].toString() == "\"message\"" }
        val quotes = messages.associate { it["timestamp"].toString().toLong() to it["quote"]?.jsonObject }
        val blanked = mapOf(T0 + 10 to (T0 + 1 to SELF), T0 + 11 to (T0 + 2 to PEER), T0 + 12 to (GONE_AT to PEER))
        blanked.forEach { (at, reference) ->
            val quote = quotes[at]
            assertNotNull(quote, "the quoting message at $at was dropped or lost its quote: ${quotes.keys}")
            assertEquals(setOf("timestamp", "authorAci", "text"), quote?.keys, "quote keys at $at: ${quote?.keys}")
            assertEquals(reference.first.toString(), quote?.get("timestamp").toString(), "quote timestamp at $at")
            assertEquals("\"${reference.second}\"", quote?.get("authorAci").toString(), "quote author at $at")
            assertEquals("\"\"", quote?.get("text").toString(), "quote text at $at")
        }
        val kept = quotes[T0 + 13]?.get("text").toString()
        assertEquals("\"$ELIGIBLE_TEXT\"", kept, "the eligible quote's text $kept")
        json.forEach { record ->
            val type = record["t"].toString().trim('"')
            val allowed = SHAPES.getValue(type)
            val required = REQUIRED.getValue(type)
            assertTrue(allowed.containsAll(record.keys), "$type carries ${record.keys - allowed}")
            assertTrue(record.keys.containsAll(required), "$type lacks ${required - record.keys}")
        }
    }

    @Test
    fun `an eligible quote round-trips unchanged and a blanked one restores as its bare reference`() {
        val store = quoting()
        val sealed = ByteArrayOutputStream()
        val plaintext = archive.encode(archive.records(store, T0 + 500, BackupTier.Paid))
        val length = archive.seal(plaintext, keys.archiveKey, sealed)
        val bytes = sealed.toByteArray()

        val opened = archive.open(length, { ByteArrayInputStream(bytes) }, keys.archiveKey)
        val plain = checkNotNull(opened) { "the archive did not open" }
        val batch = archive.toImport(checkNotNull(archive.decode(plain)) { "the archive did not parse" })
        val restored = InMemoryMessageStore()
        check(restored.importBackup(checkNotNull(batch) { "the archive did not map to rows" }))

        val bySentAt = restored.messages(CONVERSATION).associateBy { it.sentAt }
        val expected =
            mapOf(
                T0 + 10 to Quote(T0 + 1, SELF, ""),
                T0 + 11 to Quote(T0 + 2, PEER, ""),
                T0 + 12 to Quote(GONE_AT, PEER, ""),
                T0 + 13 to Quote(T0, PEER, ELIGIBLE_TEXT),
            )
        expected.forEach { (at, quote) ->
            val actual = bySentAt[at]?.quote
            assertEquals(quote, actual, "restored quote at $at: ${actual?.authorAci} text '${actual?.text}'")
        }
        assertEquals(ELIGIBLE_TEXT, bySentAt[T0]?.body, "the eligible original")
        assertEquals(setOf(T0, T0 + 10, T0 + 11, T0 + 12, T0 + 13), bySentAt.keys, "restored messages")
    }

    /** MSGR-33.9-ANDROID: the two screenshot system rows are never archived (only text, voice, attachment are). */
    @Test
    fun `a screenshot policy row, direct or group, is never archived`() {
        val store = seeded()
        val policy = MessageKind.ScreenshotPolicy
        val groupPolicy = MessageKind.GroupScreenshotPolicy
        check(store.insertMessage(MessageRow("sp", CONVERSATION, PEER, T0 + 300, body = "true", kind = policy), true))
        val groupRow = MessageRow("gp", CONVERSATION, SELF, T0 + 301, body = "true", kind = groupPolicy)
        check(store.insertMessage(groupRow, false))

        val messages = archive.records(store, T0 + 500, BackupTier.Free).filterIsInstance<BackupRecord.Message>()

        assertEquals(ORDINARY, messages.size, "archived messages ${messages.map { it.timestamp }}")
        val screenshotAt = setOf(T0 + 300, T0 + 301)
        assertTrue(messages.none { it.timestamp in screenshotAt }, "a screenshot row was archived")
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
    fun `a direct conversation archives the title its store scans, never the raw aci, a group its title`() {
        // MSGR-2.11-ANDROID: the store's scan row carries the title that is safe to archive (msgr.db's ConversationDao
        // derives it without the device address-book name), so a restore on a fresh device shows that human name —
        // a profile name, username or number — rather than the peer's raw account id.
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        store.putConversation(ConversationRow(GROUP, ConversationKind.Group, title = GROUP_TITLE))

        val records = archive.records(store, T0, BackupTier.Free)

        val titles = records.filterIsInstance<BackupRecord.Conversation>().associate { it.id to it.title }
        assertEquals(mapOf(CONVERSATION to "Ana", GROUP to GROUP_TITLE), titles, "archived conversation titles")
    }

    @Test
    fun `a restored direct chat whose newest message is incoming photos previews the name the device retitles it to`() {
        // MSGR-2.11-ANDROID: a restore keeps the archived title until the device retitles the conversation from what
        // it knows; the photos preview must follow that retitle, never show the raw aci.
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        val photos = (0 until PHOTOS).map { StoredAttachment(it, pointer("photo-$it"), AttachmentState.Ready) }
        val row =
            MessageRow(
                "photos",
                CONVERSATION,
                PEER,
                T0,
                status = MessageStatus.Read,
                kind = MessageKind.Attachment,
                attachments = photos,
            )
        check(store.insertMessage(row, incoming = true))
        val records = archive.decode(archive.encode(archive.records(store, T0 + 1, BackupTier.Free)))
        val batch = archive.toImport(checkNotNull(records) { "the archive did not parse" })
        val restored = InMemoryMessageStore()
        check(restored.importBackup(checkNotNull(batch) { "the archive did not map to rows" }))

        val retitled = restored.allConversations().single().copy(title = "Ana")
        val preview = ChatListFormat.preview(retitled).text

        assertEquals("Ana sent $PHOTOS photos", preview, "restored photos preview after the retitle")
        assertFalse(PEER in preview, "the preview shows the raw aci: $preview")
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
        const val PHOTOS = 3
        const val HOUR_SECONDS = 3_600
        const val CONVERSATION = "conv-ana"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val BODY_PREFIX = "plaintext-body-marker"
        const val SECRET = "short-lived"
        const val ELIGIBLE_TEXT = "kept-quote-marker"
        const val GONE_AT = T0 - 5_000
        const val GROUP = "group-team"
        const val GROUP_TITLE = "Team"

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
