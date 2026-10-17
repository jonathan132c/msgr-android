package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

/**
 * The streamed backup and restore (MSGR-11.28-ANDROID) over [FakeBackupServer]: the shared vectors and the sealed bytes
 * are unchanged, a corrupt final chunk imports nothing, the free-tier cap still refuses before any request, and a
 * failure or cancellation at encode, upload, download or decode leaves no temporary file and the store unchanged.
 */
class BackupStreamingTest {
    @TempDir
    lateinit var workDir: File

    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it + 5).toByte() }).derive()
    private val server = FakeBackupServer { NOW }

    private fun client(archive: BackupArchive = BackupArchive()): BackupClient {
        val clock = { NOW }
        return BackupClient(server, server, keys, workDir, clock, archive = archive)
    }

    /** [messages] messages with random [chars]-character bodies, so gzip cannot fold many into one chunk. */
    private fun seeded(
        messages: Int = 3,
        chars: Int = 40,
    ): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        val random = Random(messages)
        repeat(messages) { i ->
            val body = String(CharArray(chars) { ALPHABET[random.nextInt(ALPHABET.length)] })
            val row = MessageRow("m$i", CONVERSATION, PEER, T0 + i, body = body, status = MessageStatus.Read)
            check(store.insertMessage(row, incoming = true)) { "insert $i" }
        }
        return store
    }

    private fun leftovers(): List<String> = workDir.listFiles().orEmpty().map { it.name }

    private fun rows(store: InMemoryMessageStore): Int {
        val conversations = store.allConversations()
        return conversations.size + conversations.sumOf { store.messages(it.id).size }
    }

    /** Buffers that throw [failure] on allocation number [failAt] (from 1), counting the rest like the budget test. */
    private class FailingBuffers(
        private val failAt: Int,
        private val failure: Exception,
    ) : BackupBuffers {
        val counting = BackupMemoryBudgetTest.CountingBuffers()
        private var calls = 0

        override fun allocate(size: Int): ByteArray {
            calls++
            if (calls == failAt) throw failure
            return counting.allocate(size)
        }

        override fun release(buffer: ByteArray) = counting.release(buffer)
    }

    private fun documentedRecords(): List<BackupRecord> {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        val fence = checkNotNull(FENCE.find(File(path).readText(Charsets.UTF_8))) { "no archive-lines vector" }
        return fence.groupValues[1].lines().map { checkNotNull(BackupRecords.read(it)) { "unreadable: $it" } }
    }

    @Test
    fun `the doc's shared archive vector restores the same records and media pointers through the streamed path`() {
        val records = documentedRecords()
        val archive = BackupArchive()
        val sealed = ByteArrayOutputStream()

        val length = archive.write(records, keys.archiveKey, sealed)
        val bytes = sealed.toByteArray()
        val open = { ByteArrayInputStream(bytes) }

        assertEquals(bytes.size.toLong(), length, "write reported $length for ${bytes.size} bytes")
        assertTrue(archive.authenticate(length, open, keys.archiveKey), "the streamed archive did not authenticate")
        val streamed = archive.read(length, open, keys.archiveKey)
        assertEquals(records, streamed, "records through the streamed path")
        val legacy = archive.decode(checkNotNull(archive.open(length, open, keys.archiveKey)) { "did not open" })
        assertEquals(records, legacy, "records through the whole-in-memory path")
        val pointers = records.filterIsInstance<BackupRecord.Message>().flatMap { it.attachments }
        val batch = checkNotNull(archive.toImport(checkNotNull(streamed))) { "the vector did not map to rows" }
        assertEquals(pointers, batch.messages.flatMap { row -> row.attachments.map { it.pointer } }, "media pointers")
    }

    @Test
    fun `the doc's shared archive vector imports through the streamed restore exactly as the whole batch did`() {
        val records = documentedRecords()
        val archive = BackupArchive()
        val sealed = ByteArrayOutputStream()
        val length = archive.write(records, keys.archiveKey, sealed)
        val open = { ByteArrayInputStream(sealed.toByteArray()) }
        val batched = InMemoryMessageStore()
        check(batched.importBackup(checkNotNull(archive.toImport(records)) { "the vector did not map to rows" }))
        val streamed = InMemoryMessageStore()

        val result = archive.restore(length, open, keys.archiveKey, FakeBackupServer.Inline(streamed))

        assertEquals(ArchiveRestore.Imported(2, 2), result, "result $result")
        assertEquals(batched.allConversations(), streamed.allConversations(), "conversations, previews included")
        batched.allConversations().forEach { conversation ->
            val expected = batched.messages(conversation.id)
            val actual = streamed.messages(conversation.id)
            assertEquals(expected.map { it.copy(id = "") }, actual.map { it.copy(id = "") }, "${conversation.id} rows")
            assertEquals(
                batched.reactions(expected.map { it.id }).values.flatten().map { it.emoji },
                streamed.reactions(actual.map { it.id }).values.flatten().map { it.emoji },
                "${conversation.id} reactions",
            )
            assertEquals(
                batched.pins(conversation.id).map { it.pinnedAt },
                streamed.pins(conversation.id).map { it.pinnedAt },
                "${conversation.id} pins",
            )
        }
        val pointers = records.filterIsInstance<BackupRecord.Message>().flatMap { it.attachments }
        val restoredPointers =
            streamed.allConversations().flatMap { c -> streamed.messages(c.id).flatMap { r -> r.attachments } }
        assertEquals(pointers, restoredPointers.map { it.pointer }, "media pointers")
    }

    @Test
    fun `a cancellation while writing the rows rolls the import back and leaves no file or buffer`() {
        check(client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free).ok())
        // Two allocations per pass: authentication, validation, then the transaction's conversations,
        // messages and reactions/pins passes. Cancellation in any write pass must roll everything back.
        listOf(5, 7, 9).forEach { failAt ->
            val buffers = FailingBuffers(failAt = failAt, failure = CancellationException("cancelled"))
            val fresh = InMemoryMessageStore()

            assertThrows<CancellationException> {
                client(BackupArchive(buffers = buffers)).restore(FakeBackupServer.Inline(fresh))
            }

            assertEquals(0, rows(fresh), "allocation $failAt: rows left by a cancelled import")
            assertEquals(emptyList<String>(), leftovers(), "allocation $failAt: temporary files left")
            assertEquals(0L, buffers.counting.liveBytes, "allocation $failAt: buffers not given back")
            assertTrue(client().restore(FakeBackupServer.Inline(fresh)).ok(), "allocation $failAt: restore after")
        }
    }

    @Test
    fun `the streamed archive is byte for byte the sealed gzip the in-memory path writes, across chunks`() {
        val nonce = ByteArray(12) { (it * 3).toByte() }
        val archive = BackupArchive(newNonce = { nonce.copyOf() })
        val store = seeded(messages = 1_000, chars = 3_000)
        val records = archive.records(store, T0, BackupTier.Free)
        val legacy = ByteArrayOutputStream()
        val streamed = ByteArrayOutputStream()
        val scanned = ByteArrayOutputStream()

        archive.seal(archive.encode(records), keys.archiveKey, legacy)
        archive.write(records, keys.archiveKey, streamed)
        archive.write(FakeBackupServer.Inline(store), T0, BackupTier.Free, keys.archiveKey, scanned)

        assertTrue(streamed.size() > 2 * 1_048_576, "the archive is under two chunks: ${streamed.size()} bytes")
        assertArrayEquals(legacy.toByteArray(), streamed.toByteArray(), "streamed vs in-memory sealed archive")
        assertArrayEquals(legacy.toByteArray(), scanned.toByteArray(), "paged store scan vs in-memory sealed archive")
    }

    @Test
    fun `a corrupted final chunk restores as WrongKey and imports no rows`() {
        check(client().backUp(FakeBackupServer.Inline(seeded(messages = 600, chars = 3_000)), BackupTier.Free).ok())
        val sealed = checkNotNull(server.archiveOf(keys)) { "no archive stored" }
        check(sealed.size > 1_048_576 + 12) { "the archive has one chunk: ${sealed.size} bytes" }
        // Inside the last chunk's ciphertext: everything before it still opens and still parses.
        val at = sealed.size - 20
        server.replaceArchive(keys, sealed.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() })
        val fresh = InMemoryMessageStore()

        val result = client().restore(FakeBackupServer.Inline(fresh))

        assertEquals(BackupFailure.WrongKey, result, "result $result")
        assertEquals(0, rows(fresh), "rows imported from a corrupt archive")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left")
    }

    @Test
    fun `a free-tier archive over the cap is refused after sealing but before register or any request`() {
        val client = client().also { it.freeArchiveCap = 100 }

        val result = client.backUp(FakeBackupServer.Inline(seeded(messages = 10)), BackupTier.Free)

        assertEquals(BackupFailure.TooLargeForTier, result, "result $result")
        assertEquals(emptyList<String>(), server.calls.map { it.path }, "requests before the refusal")
        assertEquals(emptyList<String>(), server.blobCalls, "object-store calls before the refusal")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left")
        assertEquals(BackupClient.FREE_ARCHIVE_MAX_BYTES, client().freeArchiveCap, "the default cap")
        assertEquals(104_857_600L, BackupClient.FREE_ARCHIVE_MAX_BYTES, "the free tier's cap")
    }

    @Test
    fun `a paid archive over the free cap is not refused on the device`() {
        val client = client().also { it.freeArchiveCap = 100 }
        check(client.register().ok())
        check(client.setTier(BackupTier.Paid).ok())

        val result = client.backUp(FakeBackupServer.Inline(seeded(messages = 10)), BackupTier.Paid)

        assertTrue(result.ok(), "result $result")
    }

    @Test
    fun `a failure while encoding returns InvalidResponse, sends nothing and leaves no file or buffer`() {
        val buffers = FailingBuffers(failAt = 1, failure = IOException("injected"))

        val result = client(BackupArchive(buffers = buffers)).backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free)

        assertEquals(BackupFailure.InvalidResponse, result, "result $result")
        assertEquals(emptyList<String>(), server.calls.map { it.path }, "requests after an encode failure")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left")
        assertEquals(0L, buffers.counting.liveBytes, "buffers not given back")
    }

    @Test
    fun `a cancellation while sealing propagates and leaves no file or buffer`() {
        val buffers = FailingBuffers(failAt = 2, failure = CancellationException("cancelled"))
        val store = seeded()

        assertThrows<CancellationException> {
            client(BackupArchive(buffers = buffers)).backUp(FakeBackupServer.Inline(store), BackupTier.Free)
        }

        assertEquals(emptyList<String>(), leftovers(), "temporary files left")
        assertEquals(0L, buffers.counting.liveBytes, "buffers not given back")
        assertEquals(emptyList<String>(), server.blobCalls, "object-store calls after the cancellation")
    }

    @Test
    fun `an upload failure or cancellation leaves no file and stores no archive`() {
        server.putFailure = IOException("connection reset")

        val failed = client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free)

        assertEquals(BackupFailure.NetworkUnavailable, failed, "result $failed")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left after a failed upload")
        assertNull(server.archiveOf(keys), "an archive was stored")

        server.putFailure = CancellationException("cancelled")
        assertThrows<CancellationException> { client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free) }
        assertEquals(emptyList<String>(), leftovers(), "temporary files left after a cancelled upload")
    }

    @Test
    fun `a download failure, refusal or cancellation leaves no file and imports nothing`() {
        check(client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free).ok())
        val fresh = InMemoryMessageStore()

        server.getFailure = IOException("connection reset")
        val failed = client().restore(FakeBackupServer.Inline(fresh))
        assertEquals(BackupFailure.NetworkUnavailable, failed, "failed download $failed")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left after a failed download")

        server.getFailure = null
        server.getStatus = 500
        val refused = client().restore(FakeBackupServer.Inline(fresh))
        assertEquals(BackupFailure.Rejected(500), refused, "refused download $refused")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left after a refused download")

        server.getStatus = null
        server.getFailure = CancellationException("cancelled")
        assertThrows<CancellationException> { client().restore(FakeBackupServer.Inline(fresh)) }
        assertEquals(emptyList<String>(), leftovers(), "temporary files left after a cancelled download")
        assertEquals(0, rows(fresh), "rows imported")
    }

    @Test
    fun `an archive that opens but does not parse imports nothing and leaves no file`() {
        check(client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free).ok())
        val header = BackupRecords.write(BackupRecord.Header(T0, BackupTier.Free))
        val plaintexts =
            mapOf(
                "not gzip" to "plainly not gzip".toByteArray(),
                "an unreadable line" to gzip(listOf(header, """{"t":"message"}""")),
                "a truncated gzip" to gzip(listOf(header)).let { it.copyOf(it.size - 4) },
            )
        plaintexts.forEach { (name, plaintext) ->
            val sealed = ByteArrayOutputStream().also { BackupArchive().seal(plaintext, keys.archiveKey, it) }
            server.replaceArchive(keys, sealed.toByteArray())
            val fresh = InMemoryMessageStore()

            val result = client().restore(FakeBackupServer.Inline(fresh))

            assertEquals(BackupFailure.InvalidResponse, result, "$name: result $result")
            assertEquals(0, rows(fresh), "$name: rows imported")
            assertEquals(emptyList<String>(), leftovers(), "$name: temporary files left")
        }
    }

    @Test
    fun `a cancellation while parsing propagates, imports nothing and leaves no file or buffer`() {
        check(client().backUp(FakeBackupServer.Inline(seeded()), BackupTier.Free).ok())
        // Allocations 1 and 2 are the authentication pass; 3 is the parsing pass's first buffer.
        val buffers = FailingBuffers(failAt = 3, failure = CancellationException("cancelled"))
        val fresh = InMemoryMessageStore()

        assertThrows<CancellationException> {
            client(BackupArchive(buffers = buffers)).restore(FakeBackupServer.Inline(fresh))
        }

        assertEquals(0, rows(fresh), "rows imported")
        assertEquals(emptyList<String>(), leftovers(), "temporary files left")
        assertEquals(0L, buffers.counting.liveBytes, "buffers not given back")
    }

    private fun BackupResult<*>.ok() = this is BackupResult.Success

    private fun gzip(lines: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(lines.joinToString("\n").toByteArray()) }
        return out.toByteArray()
    }

    private companion object {
        const val NOW = 1_760_000_000_000L
        const val T0 = 1_700_000_000_000L
        const val CONVERSATION = "conv-ana"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val FENCE = Regex("```[a-z]+ backup-vector=archive-lines\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
    }
}
