package app.msgr.android.attachments

import java.io.InputStream

/**
 * Recognises a photo by its leading bytes (JPEG, PNG, WebP), so one whose provider reports a wrong MIME type is still
 * re-encoded and loses its location metadata (MSGR-5.4-ANDROID review fix). Reads at most [HEAD_BYTES] bytes.
 */
object ImageSignature {
    /** True when [input] starts with a JPEG, PNG or WebP signature. */
    fun matches(input: InputStream): Boolean {
        val head = head(input)
        return at(head, 0, JPEG) || at(head, 0, PNG) || (at(head, 0, RIFF) && at(head, WEBP_OFFSET, WEBP))
    }

    /** Up to [HEAD_BYTES] leading bytes (InputStream.readNBytes needs API 33). */
    private fun head(input: InputStream): ByteArray {
        val bytes = ByteArray(HEAD_BYTES)
        var filled = 0
        while (filled < HEAD_BYTES) {
            val read = input.read(bytes, filled, HEAD_BYTES - filled)
            if (read < 0) break
            filled += read
        }
        return bytes.copyOf(filled)
    }

    private fun at(
        head: ByteArray,
        offset: Int,
        signature: ByteArray,
    ): Boolean = head.size >= offset + signature.size && signature.indices.all { head[offset + it] == signature[it] }

    private const val HEAD_BYTES = 12
    private const val WEBP_OFFSET = 8
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
    private val RIFF = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WEBP = "WEBP".toByteArray(Charsets.US_ASCII)
}
