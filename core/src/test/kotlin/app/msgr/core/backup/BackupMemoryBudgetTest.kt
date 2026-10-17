package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.BackupImport
import app.msgr.core.messaging.BackupImportSink
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.IdentityHashMap
import kotlin.random.Random

/**
 * MSGR-11.28-ANDROID: a backup and a restore run within [BACKUP_MEMORY_BUDGET_BYTES] of live archive buffers however
 * long the archive is, and never hold the archive's rows either. Every buffer comes from [BackupBuffers], so
 * [CountingBuffers] sees each one; every store call goes through [ProbeStore], which refuses the whole-history reads
 * and whole-batch import, records the largest page and where in the archive's bytes each read or write happened. The
 * bodies are random so gzip cannot shrink a big archive into one chunk.
 */
class BackupMemoryBudgetTest {
    @TempDir
    lateinit var workDir: File

    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { (it + 11).toByte() }).derive()

    /** Counts live bytes handed out and not yet released, and the peak of that count. */
    class CountingBuffers : BackupBuffers {
        private val live = IdentityHashMap<ByteArray, Int>()
        var liveBytes = 0L
            private set
        var peakBytes = 0L
            private set

        override fun allocate(size: Int): ByteArray {
            val buffer = ByteArray(size)
            live[buffer] = size
            liveBytes += size
            peakBytes = maxOf(peakBytes, liveBytes)
            return buffer
        }

        override fun release(buffer: ByteArray) {
            val size = checkNotNull(live.remove(buffer)) { "released a buffer that was not allocated, or twice" }
            liveBytes -= size
        }
    }

    /**
     * [inner] as the backup code sees it: the whole-history read and the whole-batch import throw (the pre-fix
     * allocations), every page is measured, and [position] — how far the archive's bytes have got — is noted at the
     * last page read and at the first and last row written.
     */
    private class ProbeStore(
        private val inner: InMemoryMessageStore,
        private val position: () -> Long,
    ) : MessageStore by inner {
        var largestPage = 0
        var positionAtLastPage = -1L
        var positionAtFirstWrite = -1L
        var rowsWritten = 0

        override fun messages(conversationId: String): List<MessageRow> = error("whole history read by backup")

        override fun importBackup(batch: BackupImport): Boolean = error("a whole-archive batch was imported")

        override fun allConversations(): List<ConversationRow> = error("all conversations retained by backup")

        override fun pins(conversationId: String): List<app.msgr.core.messaging.StoredPin> {
            error("all pins retained by backup")
        }

        override fun reactions(messageIds: Collection<String>) = error("all reactions retained by backup")

        override fun messagesPage(
            conversationId: String,
            after: MessageCursor?,
            limit: Int,
        ): List<MessageRow> = inner.messagesPage(conversationId, after, limit).also {
            largestPage = maxOf(largestPage, it.size)
            positionAtLastPage = position()
        }

        override fun importBackupStream(
            fill: (BackupImportSink) -> Boolean,
        ): Boolean = inner.importBackupStream { sink ->
            fill(
                object : BackupImportSink by sink {
                    override fun archiveMessage(row: MessageRow): Boolean {
                        if (rowsWritten++ == 0) positionAtFirstWrite = position()
                        return sink.archiveMessage(row)
                    }
                },
            )
        }
    }

    /** An output that counts what it has been given. */
    private class CountingOutput(
        output: OutputStream,
    ) : FilterOutputStream(output) {
        var count = 0L

        override fun write(b: Int) {
            count++
            out.write(b)
        }

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            count += len
            out.write(b, off, len)
        }
    }

    /** An input that counts what it has handed out. */
    private class CountingInput(
        input: InputStream,
    ) : FilterInputStream(input) {
        var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count++ }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    private class Run(
        val sealedBytes: Long,
        val backupPeak: Long,
        val restorePeak: Long,
        val liveAfter: Long,
        val restored: Int,
        val largestPage: Int,
    )

    private fun seeded(messages: Int): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        val random = Random(messages)
        repeat(messages) { i ->
            val body = String(CharArray(BODY_CHARS) { ALPHABET[random.nextInt(ALPHABET.length)] })
            val row = MessageRow("m$i", CONVERSATION, PEER, T0 + i, body = body, status = MessageStatus.Read)
            check(store.insertMessage(row, incoming = true)) { "insert $i" }
        }
        return store
    }

    private fun run(messages: Int): Run {
        val server = FakeBackupServer { NOW }
        val backupBuffers = CountingBuffers()
        val backup =
            BackupClient(server, server, keys, workDir, { NOW }, archive = BackupArchive(buffers = backupBuffers))
        val source = ProbeStore(seeded(messages)) { 0L }
        val backedUp = backup.backUp(FakeBackupServer.Inline(source), BackupTier.Free)
        check(backedUp is BackupResult.Success) { "backup of $messages messages: $backedUp" }

        val restoreBuffers = CountingBuffers()
        val restore =
            BackupClient(server, server, keys, workDir, { NOW }, archive = BackupArchive(buffers = restoreBuffers))
        val fresh = InMemoryMessageStore()
        val restored = restore.restore(FakeBackupServer.Inline(ProbeStore(fresh) { 0L }))
        check(restored is BackupResult.Success) { "restore of $messages messages: $restored" }
        return Run(
            sealedBytes = backedUp.value.archiveBytes,
            backupPeak = backupBuffers.peakBytes,
            restorePeak = restoreBuffers.peakBytes,
            liveAfter = backupBuffers.liveBytes + restoreBuffers.liveBytes,
            restored = fresh.messages(CONVERSATION).size,
            largestPage = source.largestPage,
        )
    }

    @Test
    fun `peak live archive buffers stay within the documented budget and do not grow with the archive`() {
        val runs = SIZES.associateWith { run(it) }
        val report =
            runs.entries.joinToString { (n, r) -> "$n msgs/${r.sealedBytes} B: ${r.backupPeak}+${r.restorePeak}" }

        val largest = runs.getValue(SIZES.last())
        assertTrue(largest.sealedBytes > 3 * BACKUP_MEMORY_BUDGET_BYTES, "the largest archive is too small: $report")
        runs.forEach { (messages, run) ->
            assertEquals(messages, run.restored, "restored messages of $messages")
            assertTrue(run.backupPeak <= BACKUP_MEMORY_BUDGET_BYTES, "backup peak over budget: $report")
            assertTrue(run.restorePeak <= BACKUP_MEMORY_BUDGET_BYTES, "restore peak over budget: $report")
            assertEquals(0L, run.liveAfter, "buffers never released after $messages messages: $report")
            assertTrue(run.largestPage <= BACKUP_PAGE_ROWS, "a store read of ${run.largestPage} rows: $report")
        }
        val smallest = runs.getValue(SIZES.first())
        assertEquals(smallest.backupPeak, largest.backupPeak, "the backup peak grew with the archive: $report")
        assertEquals(smallest.restorePeak, largest.restorePeak, "the restore peak grew with the archive: $report")
        assertEquals(BACKUP_PAGE_ROWS, largest.largestPage, "the largest backup did not page: $report")
    }

    @Test
    fun `the store scan and the import keep pace with the archive bytes instead of holding every record`() {
        SIZES.forEach { messages ->
            val archive = BackupArchive()
            val file = File(workDir, "sealed-$messages")
            val written = CountingOutput(file.outputStream())
            val source = ProbeStore(seeded(messages)) { written.count }

            val access = FakeBackupServer.Inline(source)
            val length = written.use { archive.write(access, NOW, BackupTier.Free, keys.archiveKey, it) }

            // Pre-fix, every record was collected before the first byte was sealed: the scan ended at byte 0.
            val unsealedAtScanEnd = length - source.positionAtLastPage
            assertTrue(
                unsealedAtScanEnd <= BACKUP_MEMORY_BUDGET_BYTES,
                "$messages msgs: $unsealedAtScanEnd of $length bytes were still unsealed when the scan ended",
            )

            var reading = CountingInput(InputStream.nullInputStream())
            val open = { CountingInput(file.inputStream()).also { reading = it } }
            val fresh = InMemoryMessageStore()
            val target = ProbeStore(fresh) { reading.count }
            check(archive.authenticate(length, open, keys.archiveKey)) { "$messages msgs: did not authenticate" }

            val restored = archive.restore(length, open, keys.archiveKey, FakeBackupServer.Inline(target))

            assertEquals(ArchiveRestore.Imported(1, messages), restored, "$messages msgs restored")
            assertEquals(messages, target.rowsWritten, "$messages msgs: rows written")
            // Pre-fix, the whole object was read and parsed into a list before the first row was imported.
            assertTrue(
                target.positionAtFirstWrite in 1..BACKUP_MEMORY_BUDGET_BYTES,
                "$messages msgs: the first row was written after ${target.positionAtFirstWrite} of $length bytes",
            )
            assertEquals(messages, fresh.messages(CONVERSATION).size, "$messages msgs: rows in the store")
        }
    }

    private companion object {
        const val NOW = 1_760_000_000_000L
        const val T0 = 1_700_000_000_000L
        const val CONVERSATION = "conv-ana"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val BODY_CHARS = 3_000
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val SIZES = listOf(100, 1_000, 8_000)
    }
}
