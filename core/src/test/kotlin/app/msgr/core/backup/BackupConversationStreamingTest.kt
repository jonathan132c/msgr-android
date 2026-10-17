package app.msgr.core.backup

import app.msgr.core.messaging.BackupImportSink
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Base64
import kotlin.random.Random

/** A growing conversation count must not retain every newest message while planning restore. */
class BackupConversationStreamingTest {
    @TempDir
    lateinit var workDir: File

    @Test
    fun `conversation writes start within one chunk even when each conversation has a large newest body`() {
        val random = Random(33)
        val records = buildList {
            add(BackupRecord.Header(1L, BackupTier.Free))
            repeat(400) { index ->
                val id = "conversation-$index"
                add(BackupRecord.Conversation(id, "direct", "peer", null, id, false, false, 0))
                val body = Base64.getEncoder().encodeToString(random.nextBytes(20_000))
                add(BackupRecord.Message(id, "peer", 2L, body, null, "read", null, emptyList()))
            }
        }
        val archive = BackupArchive()
        val key = ByteArray(32) { it.toByte() }
        val file = File(workDir, "archive")
        file.outputStream().use { archive.write(records, key, it) }
        assertTrue(file.length() > BACKUP_MEMORY_BUDGET_BYTES, "fixture did not exceed fixed scratch budget")
        var position = 0L
        var firstWrite: Long? = null
        val fresh = InMemoryMessageStore()
        val store = object : MessageStore by fresh {
            override fun importBackupStream(
                fill: (BackupImportSink) -> Boolean,
            ): Boolean = fresh.importBackupStream { sink ->
                fill(object : BackupImportSink by sink {
                    override fun conversation(row: app.msgr.core.chatlist.ConversationRow) {
                        if (firstWrite == null) firstWrite = position
                        sink.conversation(row)
                    }
                })
            }
        }
        val open: () -> InputStream = {
            position = 0L
            object : FilterInputStream(file.inputStream()) {
                override fun read(): Int = `in`.read().also { if (it >= 0) position++ }

                override fun read(
                    bytes: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = `in`.read(bytes, offset, length).also {
                    if (it > 0) position += it
                }
            }
        }

        val result = archive.restore(file.length(), open, key, FakeBackupServer.Inline(store))

        assertEquals(ArchiveRestore.Imported(400, 400), result, "restore result")
        assertTrue(checkNotNull(firstWrite) <= BACKUP_MEMORY_BUDGET_BYTES, "retained every conversation before writing")
        assertEquals(400, fresh.allConversations().size, "restored conversation count")
    }
}
