package app.msgr.core.backup

import app.msgr.core.messaging.ConversationScanRow
import app.msgr.core.messaging.MessageCursor
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.PinCursor
import app.msgr.core.messaging.StoredPin
import app.msgr.core.messaging.StoredReaction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * msgr.db's single writer in miniature (MSGR-11.29-ANDROID): ONE thread, FIFO, and [withStore] blocks its caller until
 * the block has run on it — the shape of :app's `runBlocking(MsgrDb.dispatcher) { ... }`. Production message writes
 * queue on the same thread through [write], so a test sees exactly whether they can run while a backup is mid-scan.
 *
 * [beforeHold] runs on the CALLER's thread before hold number n (from 1) is queued, i.e. between holds: a pause or a
 * cancellation there is at a page boundary. A hold opened inside another hold fails loudly (a whole-scan hold would
 * otherwise deadlock the one thread), and every wait is bounded by [BOUND_SECONDS].
 */
class SingleWriterAccess(
    private val store: MessageStore,
    private val beforeHold: (Int) -> Unit = {},
) : BackupStoreAccess,
    AutoCloseable {
    private val writerThread = AtomicReference<Thread>()
    private val writer: ExecutorService =
        Executors.newSingleThreadExecutor { task -> Thread(task, "msgr-db-writer").also(writerThread::set) }
    private val counting = RowCountingStore(store)

    /** Store holds opened so far. */
    val holds = AtomicInteger()

    /** True while a block runs on the writer — a store hold is open. */
    @Volatile
    var holding = false
        private set

    /** The most page rows (conversations, messages, reactions, pins) one hold read. */
    @Volatile
    var largestHoldRows = 0
        private set

    override fun <T> withStore(block: (MessageStore) -> T): T {
        check(Thread.currentThread() !== writerThread.get()) { "a store hold was opened inside another hold" }
        beforeHold(holds.incrementAndGet())
        return writer.submit<T> { hold(block) }.within()
    }

    /** One hold that may span other holds' work, as the pre-fix whole-scan hold did; the block runs on the writer. */
    fun <T> legacyHold(block: (MessageStore) -> T): Future<T> = writer.submit<T> { hold(block) }

    /** A production message write queued on the writer; its own completion is the returned future. */
    fun <T> write(block: (MessageStore) -> T): Future<T> = writer.submit<T> { block(store) }

    private fun <T> hold(block: (MessageStore) -> T): T {
        holding = true
        counting.rows = 0
        try {
            return block(counting)
        } finally {
            largestHoldRows = maxOf(largestHoldRows, counting.rows)
            holding = false
        }
    }

    override fun close() {
        writer.shutdownNow()
    }

    /** [inner], counting the rows each page read returns. */
    private class RowCountingStore(
        private val inner: MessageStore,
    ) : MessageStore by inner {
        var rows = 0

        override fun conversationsPage(
            after: Long,
            limit: Int,
        ): List<ConversationScanRow> = inner.conversationsPage(after, limit).also { rows += it.size }

        override fun messagesPage(
            conversationId: String,
            after: MessageCursor?,
            limit: Int,
        ): List<MessageRow> = inner.messagesPage(conversationId, after, limit).also { rows += it.size }

        override fun reactionsPage(
            messageId: String,
            afterAuthor: String?,
            limit: Int,
        ): List<StoredReaction> = inner.reactionsPage(messageId, afterAuthor, limit).also { rows += it.size }

        override fun pinsPage(
            conversationId: String,
            after: PinCursor?,
            limit: Int,
        ): List<StoredPin> = inner.pinsPage(conversationId, after, limit).also { rows += it.size }
    }

    /** Bounds. */
    companion object {
        /** Every wait in these tests is bounded, so a regression fails instead of hanging. */
        const val BOUND_SECONDS = 30L
    }
}

/** This future's value, waited for at most [SingleWriterAccess.BOUND_SECONDS] (a TimeoutException fails the test). */
fun <T> Future<T>.within(): T = get(SingleWriterAccess.BOUND_SECONDS, TimeUnit.SECONDS)

/** True once this latch opened within [SingleWriterAccess.BOUND_SECONDS]. */
fun CountDownLatch.within(): Boolean = await(SingleWriterAccess.BOUND_SECONDS, TimeUnit.SECONDS)
