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
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream

/** The secure-backup client over [FakeBackupServer] (MSGR-9.2-ANDROID): tier limits, media dedup, restore. */
class BackupClientTest {
    @TempDir
    lateinit var workDir: File

    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it + 3).toByte() }).derive()
    private val server = FakeBackupServer { NOW }

    private fun client(withKeys: BackupKeys = keys) = BackupClient(server, server, withKeys, workDir, clock = { NOW })

    private fun seeded(attachments: Int = 0): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        repeat(TEXTS) { i ->
            store.insertMessage(
                MessageRow("t$i", CONVERSATION, PEER, T0 + i, body = "hello $i", status = MessageStatus.Read),
                incoming = true,
            )
        }
        repeat(attachments) { i ->
            val pointer = pointer("att-$i")
            val row =
                MessageRow(
                    "a$i",
                    CONVERSATION,
                    SELF,
                    T0 + TEXTS + i,
                    status = MessageStatus.Sent,
                    kind = MessageKind.Attachment,
                    attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Ready)),
                )
            store.insertMessage(row, incoming = false)
        }
        return store
    }

    private fun media(count: Int): FakeBackupServer.Media {
        val plaintexts = (0 until count).associate { ("a$it" to 0) to ByteArray(PHOTO_BYTES) { b -> b.toByte() } }
        return FakeBackupServer.Media(plaintexts)
    }

    @Test
    fun `a free-tier archive over 100 MiB is refused with TooLargeForTier before any HTTP call`() {
        val over = SealedObject(BackupClient.FREE_ARCHIVE_MAX_BYTES + 1) { error("an oversized archive was read") }

        val result = client().uploadArchive(over, BackupTier.Free)

        assertEquals(BackupFailure.TooLargeForTier, result, "result $result")
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls, "requests ${server.calls.map { it.path }}")
        assertEquals(emptyList<String>(), server.blobCalls, "object-store calls ${server.blobCalls}")
    }

    @Test
    fun `exactly 100 MiB is not refused on the device`() {
        val client = client()
        check(client.register() is BackupResult.Success)
        val calls = server.calls.size
        val at = SealedObject(BackupClient.FREE_ARCHIVE_MAX_BYTES) { ByteArray(0).inputStream() }

        // The fake object store refuses the short body by throwing; what is pinned is that the request went out.
        runCatching { client.uploadArchive(at, BackupTier.Free) }

        assertEquals(BackupClient.UPLOAD_URL_PATH, server.calls.getOrNull(calls)?.path, "no upload-url at the cap")
    }

    @Test
    fun `the paid tier uploads each of three attachments once, and a second run uploads none`() {
        val store = seeded(attachments = 3)
        val access = FakeBackupServer.Inline(store)
        val client = client()
        check(client.register() is BackupResult.Success)
        check(client.setTier(BackupTier.Paid) == BackupResult.Success(BackupTier.Paid))

        val first = client.backUp(access, BackupTier.Paid, media(3))
        val afterFirst = server.callsTo(BackupClient.MEDIA_UPLOAD_URL_PATH).size
        val second = client.backUp(access, BackupTier.Paid, media(3))
        val afterSecond = server.callsTo(BackupClient.MEDIA_UPLOAD_URL_PATH).size

        assertEquals(3, (first as? BackupResult.Success)?.value?.mediaUploaded, "first run $first")
        assertEquals(3, afterFirst, "media upload-url requests on the first run")
        assertEquals(0, (second as? BackupResult.Success)?.value?.mediaUploaded, "second run $second")
        assertEquals(3, afterSecond, "the second run requested media upload URLs again")
        assertTrue((0 until 3).all { store.isMediaBackedUp("att-$it") }, "backup_media rows missing")
        assertEquals(2, server.callsTo(BackupClient.UPLOAD_URL_PATH).size, "one archive upload per run")
    }

    @Test
    fun `a stored cross-conversation pin never becomes an archive pin on a different target`() {
        val store = seeded()
        store.putConversation(ConversationRow("other", ConversationKind.Direct, peerAci = SELF, title = "Other"))
        check(
            store.insertMessage(
                MessageRow("other-target", "other", PEER, T0, body = "other", status = MessageStatus.Read),
                incoming = true,
            ),
        )
        store.putPin("other", "t0", T0 + 1)

        val pins = BackupArchive().records(store, T0, BackupTier.Free).filterIsInstance<BackupRecord.Pin>()

        assertEquals(emptyList<BackupRecord.Pin>(), pins, "cross-conversation pin leaked into archive")
    }

    @Test
    fun `paid media uses a later available duplicate across conversations without retaining a seen set`() {
        val store = seeded(attachments = 1)
        store.putConversation(ConversationRow("second", ConversationKind.Direct, peerAci = SELF, title = "Other"))
        check(
            store.insertMessage(
                MessageRow(
                    "fallback",
                    "second",
                    SELF,
                    T0 + 99,
                    status = MessageStatus.Sent,
                    kind = MessageKind.Attachment,
                    attachments = listOf(StoredAttachment(0, pointer("att-0"), AttachmentState.Ready)),
                ),
                incoming = false,
            ),
        )
        var insideStore = false
        val access = object : BackupStoreAccess {
            override fun <T> withStore(block: (MessageStore) -> T): T {
                insideStore = true
                return try {
                    block(store)
                } finally {
                    insideStore = false
                }
            }
        }
        val source = BackupMediaSource { messageId, _ ->
            check(!insideStore) { "media IO holds the store lock" }
            if (messageId == "fallback") ByteArray(PHOTO_BYTES).inputStream() else null
        }
        val client = client()
        check(client.register() is BackupResult.Success)
        check(client.setTier(BackupTier.Paid) is BackupResult.Success)

        val first = client.backUp(access, BackupTier.Paid, source)
        val again = client.backUp(access, BackupTier.Paid, source)

        assertEquals(1, (first as? BackupResult.Success)?.value?.mediaUploaded, "fallback was skipped: $first")
        assertEquals(0, (again as? BackupResult.Success)?.value?.mediaUploaded, "persisted dedup was lost: $again")
        assertEquals(1, server.callsTo(BackupClient.MEDIA_UPLOAD_URL_PATH).size, "duplicate media requests")
    }

    @Test
    fun `the free tier uploads the archive and no media`() {
        val store = seeded(attachments = 2)

        val result = client().backUp(FakeBackupServer.Inline(store), BackupTier.Free, media(2))

        assertTrue(result is BackupResult.Success, "result $result")
        assertEquals(0, server.callsTo(BackupClient.MEDIA_UPLOAD_URL_PATH).size, "media uploads on the free tier")
        assertTrue(server.archiveOf(keys) != null, "no archive stored")
    }

    @Test
    fun `a restore with a wrong key gets WrongKey from a 401 and leaves every table's row count unchanged`() {
        val target = seeded()
        val before = counts(target)
        check(client().register() is BackupResult.Success)
        server.infoStatus = 401

        val result = client().restore(FakeBackupServer.Inline(target))

        assertEquals(BackupFailure.WrongKey, result, "result $result")
        assertEquals(before, counts(target), "row counts changed")
        val info = server.callsTo(BackupClient.INFO_PATH).single()
        assertEquals(HttpMethod.GET, info.method, "the info request")
        assertTrue(BackupAuth.SIGNATURE_HEADER in info.headers.keys, "GET /backups/info was not signed")
    }

    @Test
    fun `a key that names no backup is WrongKey too, and the store is untouched`() {
        client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free)
        val fresh = InMemoryMessageStore()
        val other = RecoveryKey.generate().derive()

        val result = client(other).restore(FakeBackupServer.Inline(fresh))

        assertEquals(BackupFailure.WrongKey, result, "result $result")
        assertEquals(listOf(0, 0, 0, 0), counts(fresh), "a wrong-key restore wrote rows")
    }

    @Test
    fun `a backup restores into an empty store, and not into one that holds conversations`() {
        val source = seeded(attachments = 1)
        check(client().backUp(FakeBackupServer.Inline(source), BackupTier.Free) is BackupResult.Success)
        val fresh = InMemoryMessageStore()

        val restored = client().restore(FakeBackupServer.Inline(fresh))
        val again = client().restore(FakeBackupServer.Inline(fresh))

        assertEquals(BackupResult.Success(RestoreReport(1, TEXTS + 1)), restored, "restore $restored")
        val bodies = fresh.messages(CONVERSATION).map { it.body }
        assertEquals(source.messages(CONVERSATION).map { it.body }, bodies, "restored bodies")
        assertEquals(BackupFailure.StoreNotEmpty, again, "a second restore $again")
    }

    @Test
    fun `a paid media copy downloads and opens under its media key`() {
        val store = seeded(attachments = 1)
        val client = client()
        check(client.register() is BackupResult.Success)
        check(client.setTier(BackupTier.Paid) is BackupResult.Success)
        check(client.backUp(FakeBackupServer.Inline(store), BackupTier.Paid, media(1)) is BackupResult.Success)
        val sink = ByteArrayOutputStream()

        val result = client.downloadMedia("att-0", sink)

        assertEquals(BackupResult.Success(Unit), result, "download $result")
        assertArrayEquals(ByteArray(PHOTO_BYTES) { it.toByte() }, sink.toByteArray(), "media plaintext")
        val stored = server.objects.entries.single { it.key.contains("/media/") }.value
        assertTrue(stored.size > PHOTO_BYTES, "the media object is not sealed: ${stored.size} bytes")
    }

    @Test
    fun `free and paid uploads keep a quoting message but none of an excluded original's quoted text`() {
        val store = seeded()
        val timer =
            ExpiryRules.outgoing(MessageRow("timer", CONVERSATION, SELF, T0 + 50, body = "$SECRET hour"), HOUR_SECONDS)
        check(store.insertMessage(timer.copy(status = MessageStatus.Sent), incoming = false))
        val once = StoredAttachment(0, pointer("once-1").copy(viewOnce = true), AttachmentState.Pending)
        val viewOnce =
            MessageRow("once", CONVERSATION, PEER, T0 + 51, kind = MessageKind.ViewOnce, attachments = listOf(once))
        check(store.insertMessage(viewOnce.copy(status = MessageStatus.Read), incoming = true))
        val quotes =
            listOf(
                Quote(T0 + 50, SELF, "$SECRET hour"),
                Quote(T0 + 51, PEER, "$SECRET once"),
                Quote(T0 - 1, PEER, "$SECRET gone"),
                Quote(T0, PEER, "hello 0"),
            )
        quotes.forEachIndexed { i, quote ->
            val row = MessageRow("q$i", CONVERSATION, SELF, T0 + 60 + i, body = "reply $i", quote = quote)
            check(store.insertMessage(row.copy(status = MessageStatus.Sent), incoming = false))
        }
        val client = client()
        check(client.register() is BackupResult.Success)

        listOf(BackupTier.Free, BackupTier.Paid).forEach { tier ->
            check(client.setTier(tier) is BackupResult.Success) { "setTier $tier" }
            val result = client.backUp(FakeBackupServer.Inline(store), tier)
            assertTrue(result is BackupResult.Success, "$tier backup $result")
            val sealed = checkNotNull(server.archiveOf(keys)) { "no $tier archive stored" }
            val opened = BackupArchive().open(sealed.size.toLong(), { ByteArrayInputStream(sealed) }, keys.archiveKey)
            val plaintext = checkNotNull(opened) { "the $tier archive did not open" }
            val text = String(GZIPInputStream(ByteArrayInputStream(plaintext)).readBytes(), Charsets.UTF_8)
            val records = checkNotNull(BackupArchive().decode(plaintext)) { "the $tier archive did not parse" }

            assertFalse(text.contains(SECRET), "the $tier archive holds excluded quoted text")
            val quoted = records.filterIsInstance<BackupRecord.Message>().associate { it.timestamp to it.quote }
            val expected =
                quotes.mapIndexed { i, quote ->
                    T0 + 60 + i to if (i == quotes.lastIndex) quote else quote.copy(text = "")
                }
            assertEquals(expected.toMap(), quoted.filterKeys { it >= T0 + 60 }, "$tier quoting messages")
        }
    }

    @Test
    fun `delete calls DELETE backups and a backup already gone counts as deleted`() {
        val client = client()
        check(client.register() is BackupResult.Success)

        val first = client.delete()
        val second = client.delete()

        assertEquals(BackupResult.Success(Unit), first, "first delete $first")
        assertEquals(BackupResult.Success(Unit), second, "second delete $second")
        assertEquals(2, server.calls.count { it.method == HttpMethod.DELETE && it.path == "/backups" }, "DELETEs")
    }

    /** conversations, messages, reactions and attachments counted through the store's public reads. */
    private fun counts(store: InMemoryMessageStore): List<Int> {
        val conversations = store.allConversations()
        val messages = conversations.flatMap { store.messages(it.id) }
        val reactions = store.reactions(messages.map { it.id }).values.sumOf { it.size }
        return listOf(conversations.size, messages.size, reactions, messages.sumOf { it.attachments.size })
    }

    private fun pointer(id: String) = AttachmentPointer(
        attachmentId = id,
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = PHOTO_BYTES.toLong(),
        contentType = "image/jpeg",
    )

    private companion object {
        const val NOW = 1_760_000_000_000L
        const val T0 = 1_700_000_000_000L
        const val TEXTS = 4
        const val PHOTO_BYTES = 3_000
        const val CONVERSATION = "conv-ana"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val HOUR_SECONDS = 3_600
        const val SECRET = "short-lived"
    }
}
