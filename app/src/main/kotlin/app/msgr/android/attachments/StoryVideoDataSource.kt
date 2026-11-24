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
    private val store: EncryptedStoryStore,
    private val story: StoredStory,
) : BaseDataSource(false) {
    private var input: InputStream? = null
    private var remaining = 0L
    private var opened = false

    @Suppress("TooGenericExceptionCaught") // Re-throw unchanged after closing input, including Keystore failures.
    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val size = checkNotNull(story.attachment).size
        if (dataSpec.position > size) throw EOFException("story seek past end")
        val stream = store.openPlaintext(story)
        try {
            var skip = dataSpec.position
            val scratch = ByteArray(SCRATCH_BYTES)
            while (skip > 0) {
                val read = stream.read(scratch, 0, minOf(skip, scratch.size.toLong()).toInt())
                if (read < 0) throw EOFException("short story")
                skip -= read
            }
            input = stream
            remaining = size - dataSpec.position
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
            opened = true
            transferStarted(dataSpec)
            return remaining
        } catch (e: Exception) {
            // Close also when a Keystore read or skip fails before Media3 considers the data source open.
            stream.close()
            throw e
        }
    }

    @Suppress("ReturnCount") // DataSource's zero-length read and end-of-input guards precede actual input.
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val count = checkNotNull(input).read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (count < 0) throw EOFException("short story")
        remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = if (opened) URI else null

    override fun close() {
        try {
            input?.close()
        } finally {
            input = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        val URI: Uri = "story://local/media".toUri()
        private const val SCRATCH_BYTES = 32 * 1024
    }
}
