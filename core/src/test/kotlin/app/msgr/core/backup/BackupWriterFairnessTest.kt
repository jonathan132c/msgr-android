package app.msgr.core.backup

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * MSGR-11.29-ANDROID: ordinary message writes make progress while a large backup scan is under way. msgr.db's single
 * writer is modelled by [SingleWriterAccess]; the backup is paused at a page boundary on a latch, a production insert
 * and a delivery-receipt update are queued on the writer, and each write's own future is awaited (bounded) before the
 * backup is released — so the order of events is decided by the code under test, never by a sleep.
 *
 * The pre-fix half replays the same scenario through the shape the ticket names — the whole scan inside ONE store
 * hold — and shows the same writes cannot run until that backup ends. The production half also asserts what makes it
 * fair rather than lucky: no archive byte is written while a hold is open, and no hold reads more than one page.
 */
class BackupWriterFairnessTest {
    private val key = ByteArray(32) { (it + 13).toByte() }

    /** A store holding [MESSAGES] outgoing messages, each Sent: large enough for many page holds. */
    private fun seeded(): InMemoryMessageStore {
        val store = InMemoryMessageStore()
        store.putConversation(ConversationRow(CONVERSATION, ConversationKind.Direct, peerAci = PEER, title = "Ana"))
        repeat(MESSAGES) { i ->
            val row = MessageRow("m$i", CONVERSATION, SELF, T0 + i, body = "message $i", status = MessageStatus.Sent)
            check(store.insertMessage(row, incoming = false)) { "insert $i" }
        }
        return store
    }

    /** Output that counts the bytes it was given while [access] had a store hold open. */
    private class HoldCheckingOutput(
        private val access: SingleWriterAccess,
    ) : OutputStream() {
        val bytes = ByteArrayOutputStream()

        @Volatile
        var bytesInsideHold = 0L

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            if (access.holding) bytesInsideHold += len
            bytes.write(b, off, len)
        }
    }

    /** A pause at hold [PAUSE_AT]: logs, opens [paused], then waits (bounded) for [resume]. */
    private fun pauseAt(
        events: ConcurrentLinkedQueue<String>,
        paused: CountDownLatch,
        resume: CountDownLatch,
    ): (Int) -> Unit = { hold ->
        if (hold == PAUSE_AT) {
            events += "paused"
            paused.countDown()
            check(resume.within()) { "the backup was never resumed" }
        }
    }

    /** The two writes the ticket names, each logging its own completion into [events] on the writer thread. */
    private fun queueWrites(
        access: SingleWriterAccess,
        events: ConcurrentLinkedQueue<String>,
    ): Pair<Future<Boolean>, Future<Int>> {
        val arrival =
            MessageRow("new", CONVERSATION, PEER, T0 + MESSAGES, body = "hi", status = MessageStatus.Delivered)
        val insert =
            access.write { store ->
                store.insertMessage(arrival, incoming = true).also { events += "insert" }
            }
        val receipt =
            access.write { store ->
                store.advanceStatus(CONVERSATION, SELF, listOf(T0), MessageStatus.Delivered).also {
                    events += "receipt"
                }
            }
        return insert to receipt
    }

    @Test
    fun `a queued message insert and receipt update complete while a large backup is paused between pages`() {
        val store = seeded()
        val events = ConcurrentLinkedQueue<String>()
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val runner = Executors.newSingleThreadExecutor()
        SingleWriterAccess(store, pauseAt(events, paused, resume)).use { access ->
            val output = HoldCheckingOutput(access)
            val backup =
                runner.submit<Long> {
                    BackupArchive().write(access, T0, BackupTier.Free, key, output).also { events += "backup-end" }
                }
            assertTrue(paused.within(), "the backup never reached hold $PAUSE_AT: $events")

            val (insert, receipt) = queueWrites(access, events)

            assertTrue(insert.within(), "the insert was refused")
            assertEquals(1, receipt.within(), "rows the receipt advanced")
            assertFalse(backup.isDone, "the backup ended before it was resumed: $events")
            resume.countDown()
            val length = backup.within()

            assertEquals(listOf("paused", "insert", "receipt", "backup-end"), events.toList(), "event order")
            assertTrue(access.holds.get() > PAUSE_AT, "the scan made only ${access.holds.get()} holds")
            assertEquals(0L, output.bytesInsideHold, "archive bytes written while the store was held")
            assertTrue(
                access.largestHoldRows <= BACKUP_PAGE_ROWS,
                "one hold read ${access.largestHoldRows} rows (page is $BACKUP_PAGE_ROWS)",
            )
            assertEquals(MessageStatus.Delivered, store.message("m0")?.status, "the receipt's update")
            val bytes = output.bytes.toByteArray()
            val records = BackupArchive().read(length, { ByteArrayInputStream(bytes) }, key)
            val archived = records?.count { it is BackupRecord.Message } ?: 0
            assertTrue(archived >= MESSAGES, "the archive holds $archived of $MESSAGES messages")
        }
        runner.shutdownNow()
    }

    @Test
    fun `the pre-fix whole-scan store hold starves the same queued writes until the backup ends`() {
        val store = seeded()
        val events = ConcurrentLinkedQueue<String>()
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        SingleWriterAccess(store).use { access ->
            val output = HoldCheckingOutput(access)
            // Pre-fix BackupClient.backUp: the whole archive built inside ONE access.withStore { }. The pause sits at
            // the same page boundary, but that boundary is now inside the hold, on the writer's one thread.
            val backup =
                access.legacyHold { held ->
                    val inner = PausingInline(held, pauseAt(events, paused, resume))
                    BackupArchive().write(inner, T0, BackupTier.Free, key, output).also { events += "backup-end" }
                }
            assertTrue(paused.within(), "the backup never reached hold $PAUSE_AT: $events")

            val (insert, receipt) = queueWrites(access, events)

            // The writer's one thread is parked inside the backup's hold: these cannot have run, by construction.
            assertFalse(insert.isDone || receipt.isDone, "a write ran inside the backup's hold: $events")
            resume.countDown()
            backup.within()
            insert.within()
            receipt.within()

            assertEquals(listOf("paused", "backup-end", "insert", "receipt"), events.toList(), "starved event order")
            assertTrue(output.bytesInsideHold > 0, "the detector saw no byte written inside the hold")
            assertTrue(access.largestHoldRows > BACKUP_PAGE_ROWS, "the detector saw a one-page hold")
        }
    }

    /** Inline access that calls [beforeHold] with each hold's number, as [SingleWriterAccess] does. */
    private class PausingInline(
        private val store: MessageStore,
        private val beforeHold: (Int) -> Unit,
    ) : BackupStoreAccess {
        private var holds = 0

        override fun <T> withStore(block: (MessageStore) -> T): T {
            beforeHold(++holds)
            return block(store)
        }
    }

    private companion object {
        const val MESSAGES = 120
        const val PAUSE_AT = 60
        const val T0 = 1_700_000_000_000L
        const val CONVERSATION = "conv-ana"
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
