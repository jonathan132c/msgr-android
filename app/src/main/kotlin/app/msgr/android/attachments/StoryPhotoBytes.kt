package app.msgr.android.attachments

import app.msgr.core.content.AttachmentPointer
import java.io.InputStream

/** A story photo's plaintext read into memory under a byte cap: the size is the sender's to choose. */
object StoryPhotoBytes {
    /** The same 16 MiB the conversation reads a GIF into memory under. */
    const val MAX_BYTES = AttachmentPointer.MAX_GIF_BYTES

    /**
     * All of [input], or null once it passes [maxBytes] (stops reading there, so a larger file is never buffered).
     * [expected] (the pointer's size, already within the cap) pre-sizes the array the input is read straight into;
     * when the input ends exactly there that array is returned as is, so the photo is held once, never copied
     * (MSGR-11.184-ANDROID). A shorter input is trimmed and a longer one grows the array, both within the cap.
     * Running out of memory while buffering is null too: guarded() catches only Exception, not an Error.
     */
    fun read(input: InputStream, maxBytes: Long = MAX_BYTES, expected: Long = 0): ByteArray? = try {
        readCapped(input, maxBytes, expected)
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun readCapped(input: InputStream, maxBytes: Long, expected: Long): ByteArray? {
        var data = ByteArray(expected.coerceIn(0, maxBytes).toInt())
        var total = 0
        var ended = false
        while (!ended) {
            // Full: one byte tells the end of input apart from more to come, before anything grows.
            val full = total == data.size
            val next = if (full) input.read() else 0
            when {
                full && next < 0 -> ended = true
                full && total >= maxBytes -> return null
                full -> {
                    data = data.copyOf(grown(data.size, maxBytes))
                    data[total++] = next.toByte()
                }
                else -> {
                    val read = input.read(data, total, data.size - total)
                    if (read < 0) ended = true else total += read
                }
            }
        }
        return if (total == data.size) data else data.copyOf(total)
    }

    /** At least one buffer more, doubling, never past [cap] (which is then the last size). */
    private fun grown(size: Int, cap: Long): Int = minOf(maxOf(size * 2L, size + BUFFER_BYTES.toLong()), cap).toInt()

    private const val BUFFER_BYTES = 64 * 1024
}
