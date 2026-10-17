package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher

/**
 * The fixed cipher/gzip scratch allowance (4 MiB), independent of total archive size.
 * Record data is additional: one conversation/message/reaction page of [BACKUP_PAGE_ROWS] rows, or one decoded
 * record and its attachments. Existing archives have no record-size limit, so the working set is bounded by
 * the largest individual record plus these fixed buffers, not an unconditional 4 MiB heap ceiling.
 * Neither direction retains a collection growing with total conversations, messages, reactions or media.
 * [BackupBuffers] measures the owned cipher arrays; tests separately pin bounded store access and import streaming.
 */
const val BACKUP_MEMORY_BUDGET_BYTES: Long = 4L * AttachmentCipher.CHUNK_SIZE

/**
 * The most message rows one store read of a backup scan returns (MSGR-11.28-ANDROID): the scan's row working set,
 * independent of how many messages the store holds.
 */
const val BACKUP_PAGE_ROWS: Int = 1

/**
 * Where the backup paths get their working byte arrays (MSGR-11.28-ANDROID): a seam, in the house style of the clock
 * and logger seams, so a test can count the peak of live archive bytes and prove it stays within
 * [BACKUP_MEMORY_BUDGET_BYTES] however long the archive is. Production uses [Unaccounted].
 */
interface BackupBuffers {
    /** A fresh array of [size] bytes; hand it back to [release] when done with it. */
    fun allocate(size: Int): ByteArray

    /** [buffer], from [allocate], is no longer used. */
    fun release(buffer: ByteArray)

    /** The production buffers: plain arrays, nothing counted. */
    companion object Unaccounted : BackupBuffers {
        override fun allocate(size: Int): ByteArray = ByteArray(size)

        override fun release(buffer: ByteArray) = Unit
    }
}
