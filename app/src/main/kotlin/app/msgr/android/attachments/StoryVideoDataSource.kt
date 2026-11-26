package app.msgr.android.attachments

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import app.msgr.core.stories.StoredStory
import java.io.EOFException
import java.io.InputStream

/** Reopens encrypted input for seeks; fixed scratch space and no plaintext file, URI or network fallback. */
@androidx.annotation.OptIn(UnstableApi::class)
class StoryVideoDataSource(
    private val cursor: StoryPlaintextCursor,
    private val size: Long,
) : BaseDataSource(false) {
    private var input: InputStream? = null
    private var position = 0L
    private var remaining = 0L
    private var opened = false
    private var broken = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        if (dataSpec.position > size) throw EOFException("story seek past end")
        val stream = cursor.take(dataSpec.position)
        input = stream
        position = dataSpec.position
        broken = false
        remaining = size - dataSpec.position
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    @Suppress("ReturnCount") // DataSource's zero-length read and end-of-input guards precede actual input.
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        // A failed read leaves the stream's position unknown, so close() must not park it for reuse.
        broken = true
        val count = checkNotNull(input).read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (count < 0) throw EOFException("short story")
        broken = false
        position += count
        remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = if (opened) URI else null

    override fun close() {
        val stream = input
        input = null
        try {
            if (stream != null) {
                if (broken) stream.close() else cursor.park(stream, position)
            }
        } finally {
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        val URI: Uri = "story://local/media".toUri()
    }
}

/**
 * One player's decrypting stream, kept between Media3's close and its next open: a reopen at or past the parked
 * position skips forward from there instead of decrypting again from byte 0; only a reopen behind it starts over.
 * The owner closes it after releasing the player; a stream parked after that is closed at once.
 */
class StoryPlaintextCursor(private val open: () -> InputStream) : AutoCloseable {
    /** The production cursor over [store]'s encrypted file for [story]. */
    constructor(store: EncryptedStoryStore, story: StoredStory) : this({ store.openPlaintext(story) })

    private var parked: InputStream? = null
    private var parkedAt = 0L
    private var released = false

    /** A stream positioned at [position]; the caller owns it until it is [park]ed or closed. */
    @Suppress("TooGenericExceptionCaught") // Re-throw unchanged after closing input, including Keystore failures.
    fun take(position: Long): InputStream {
        val (reuse, at) = synchronized(this) {
            val stream = parked
            parked = null
            stream to parkedAt
        }
        // MSGR-11.184-ANDROID review nit, declined: a reopen behind the parked position decrypts again from byte 0,
        // so a moov-at-end MP4 is decrypted about twice. EncryptedFile (security-crypto 1.1.0) exposes only
        // openFileInput(), a forward-only decrypting stream with no seek. Each way around it breaks a stronger rule:
        // a plaintext temp file (nothing message-related on disk in plaintext), buffering the video (the fixed-memory
        // bound), or seeking Tink's segments ourselves (no hand-rolled crypto). A second parked stream would not help:
        // reaching the moov consumes the stream that was before the mdat. The cost stays one extra sequential decrypt
        // per such open.
        val fresh = reuse == null || at > position
        if (fresh) reuse?.close()
        val stream = if (fresh) open() else checkNotNull(reuse)
        try {
            skip(stream, position - if (fresh) 0L else at)
            return stream
        } catch (e: Exception) {
            // Close also when a Keystore read or skip fails before Media3 considers the data source open.
            stream.close()
            throw e
        }
    }

    /** Keeps [stream], now at [position], for the next [take]; replaces (and closes) any stream parked before. */
    fun park(stream: InputStream, position: Long) {
        val drop = synchronized(this) {
            if (released) {
                stream
            } else {
                parked.also {
                    parked = stream
                    parkedAt = position
                }
            }
        }
        drop?.close()
    }

    override fun close() {
        val drop = synchronized(this) {
            released = true
            parked.also { parked = null }
        }
        drop?.close()
    }

    private fun skip(stream: InputStream, count: Long) {
        var skip = count
        val scratch = ByteArray(SCRATCH_BYTES)
        while (skip > 0) {
            val read = stream.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
            if (read < 0) throw EOFException("short story")
            skip -= read
        }
    }

    private companion object {
        const val SCRATCH_BYTES = 32 * 1024
    }
}
