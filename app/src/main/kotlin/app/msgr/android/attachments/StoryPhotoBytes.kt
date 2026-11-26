package app.msgr.android.attachments

import app.msgr.core.content.AttachmentPointer
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** A story photo's plaintext read into memory under a byte cap: the size is the sender's to choose. */
object StoryPhotoBytes {
    /** The same 16 MiB the conversation reads a GIF into memory under. */
    const val MAX_BYTES = AttachmentPointer.MAX_GIF_BYTES

    /**
     * All of [input], or null once it passes [maxBytes] (stops reading there, so a larger file is never buffered).
     * [expected] (the pointer's size, already within the cap) pre-sizes the buffer so it never doubles.
     * Running out of memory while buffering is null too: guarded() catches only Exception, not an Error.
     */
    fun read(input: InputStream, maxBytes: Long = MAX_BYTES, expected: Long = 0): ByteArray? = try {
        val out = ByteArrayOutputStream(expected.coerceIn(0, maxBytes).toInt())
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var read = input.read(buffer)
        while (read >= 0 && total + read <= maxBytes) {
            total += read
            out.write(buffer, 0, read)
            read = input.read(buffer)
        }
        if (read >= 0) null else out.toByteArray()
    } catch (_: OutOfMemoryError) {
        null
    }

    private const val BUFFER_BYTES = 64 * 1024
}
