package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher

/** A sealed object that does not open: a tag that fails, a length no chunked-AEAD output has, or a truncation. */
internal class UnopenableObjectException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Seals what is written to it as one sealed object's chunked AEAD into [output] (MSGR-11.28-ANDROID), byte for byte
 * what [AttachmentCipher.encrypt] writes for the same plaintext, key and nonce — both run [AttachmentCipher.sealChunk].
 * The base nonce is already written ([length] starts at its size).
 *
 * Holds back ONE plaintext chunk so the last one carries the final AAD flag: a full chunk is sealed as not-final only
 * when another byte arrives, and [finish] seals what is held as final (an empty input is one empty final chunk; an
 * exact multiple of 1 MiB ends on a full final chunk). Two buffers from [buffers] — the held chunk and one sealed chunk
 * — are all it keeps, whatever the length. [close] only gives them back; without [finish] nothing final is written.
 * [output] is never closed.
 */
internal class SealingStream(
    private val cipher: Cipher,
    private val key: ByteArray,
    private val nonce: ByteArray,
    private val output: OutputStream,
    private val buffers: BackupBuffers,
) : OutputStream() {
    private var plain: ByteArray? = buffers.allocate(AttachmentCipher.CHUNK_SIZE)
    private var sealed: ByteArray? = null
    private var held = 0
    private var index = 0L
    private var open = true

    /** The bytes written to [output] so far: the nonce, then every sealed chunk. */
    var length: Long = nonce.size.toLong()
        private set

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        val chunk = plain
        if (!open || chunk == null) throw IOException("the sealed object is finished")
        var at = off
        var left = len
        while (left > 0) {
            if (held == chunk.size) seal(chunk, final = false)
            val take = minOf(left, chunk.size - held)
            System.arraycopy(b, at, chunk, held, take)
            held += take
            at += take
            left -= take
        }
    }

    /** Seals the held chunk as the final one; returns the object's length. Nothing may be written after. */
    fun finish(): Long {
        val chunk = plain
        if (!open || chunk == null) throw IOException("the sealed object is finished")
        seal(chunk, final = true)
        open = false
        output.flush()
        return length
    }

    override fun flush() {
        output.flush()
    }

    /** Gives the buffers back; idempotent. Does not seal: an unfinished object stays unfinished. */
    override fun close() {
        open = false
        plain?.let(buffers::release)
        sealed?.let(buffers::release)
        plain = null
        sealed = null
    }

    private fun seal(
        chunk: ByteArray,
        final: Boolean,
    ) {
        val out = sealed ?: buffers.allocate(AttachmentCipher.SEALED_CHUNK_SIZE).also { sealed = it }
        val written =
            try {
                AttachmentCipher.sealChunk(cipher, key, nonce, index, final, chunk, held, out)
            } catch (e: GeneralSecurityException) {
                throw IOException("a chunk did not seal", e)
            }
        output.write(out, 0, written)
        length += written
        held = 0
        index++
    }
}

/**
 * Opens the [chunks] chunks of a sealed object's ciphertext ([ciphertextLength] bytes, after the nonce) from [input]
 * as a plaintext stream (MSGR-11.28-ANDROID): each chunk is read whole and its GCM tag checked before a byte of it is
 * served, through [AttachmentCipher.openChunk]. A failed tag or a short read throws [UnopenableObjectException]; so
 * reading to the end proves every chunk, the final flag included ([drain]). Two buffers from [buffers] — one sealed
 * chunk and its plaintext — whatever the length. [close] gives them back and closes [input].
 */
// detekt LongParameterList: the contract's inputs (key, nonce, lengths) plus the stream and the buffer seam.
@Suppress("LongParameterList")
internal class OpeningStream(
    private val cipher: Cipher,
    private val key: ByteArray,
    private val nonce: ByteArray,
    private val input: InputStream,
    private val ciphertextLength: Long,
    private val chunks: Long,
    private val buffers: BackupBuffers,
) : InputStream() {
    private var sealed: ByteArray? = buffers.allocate(AttachmentCipher.SEALED_CHUNK_SIZE)
    private var plain: ByteArray? = null
    private var index = 0L
    private var position = 0
    private var limit = 0

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE_MASK
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        val served =
            when {
                len == 0 -> 0
                !ready() -> -1
                else -> minOf(len, limit - position)
            }
        if (served > 0) {
            System.arraycopy(checkNotNull(plain), position, b, off, served)
            position += served
        }
        return served
    }

    override fun available(): Int = limit - position

    /** Opens every remaining chunk, serving nothing: true proof that the whole object opens, or a throw. */
    fun drain() {
        while (ready()) position = limit
    }

    override fun close() {
        sealed?.let(buffers::release)
        plain?.let(buffers::release)
        sealed = null
        plain = null
        input.close()
    }

    /** True when a byte is ready to serve; opens the next chunk as needed. False at the end of the last chunk. */
    private fun ready(): Boolean {
        while (position == limit) {
            if (index == chunks) return false
            openNext()
        }
        return true
    }

    // detekt ThrowsCount: a closed stream, a short object and a failed tag are three distinct refusals.
    @Suppress("ThrowsCount")
    private fun openNext() {
        val inBuffer = sealed ?: throw IOException("the sealed object is closed")
        val out = plain ?: buffers.allocate(AttachmentCipher.CHUNK_SIZE).also { plain = it }
        val final = index == chunks - 1
        val size = if (final) ciphertextLength - index * AttachmentCipher.SEALED_CHUNK_SIZE else inBuffer.size.toLong()
        if (!readFully(input, inBuffer, size.toInt())) throw UnopenableObjectException("the object ended early")
        limit =
            try {
                AttachmentCipher.openChunk(cipher, key, nonce, index, final, inBuffer, size.toInt(), out)
            } catch (e: GeneralSecurityException) {
                throw UnopenableObjectException("chunk $index did not open", e)
            }
        position = 0
        index++
    }

    private companion object {
        const val BYTE_MASK = 0xFF

        fun readFully(
            input: InputStream,
            target: ByteArray,
            size: Int,
        ): Boolean {
            var filled = 0
            while (filled < size) {
                val read = input.read(target, filled, size - filled)
                if (read < 0) return false
                filled += read
            }
            return true
        }
    }
}
