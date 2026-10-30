package app.msgr.android.attachments

import java.io.InputStream

/**
 * Recognises a photo by its leading bytes (JPEG, PNG, WebP), so one whose provider reports a wrong MIME type is still
 * re-encoded and loses its location metadata (MSGR-5.4-ANDROID review fix), and a GIF (GIF87a, GIF89a) so it is sent
 * as it is and plays animated (MSGR-5.14-ANDROID). Reads at most [HEAD_BYTES] bytes.
 */
object ImageSignature {
    /** What a file's leading bytes say it is. */
    enum class Kind {
        /** A JPEG, PNG or WebP photo: re-encoded before it is sent. */
        Photo,

        /** A GIF (GIF87a or GIF89a). */
        Gif,

        /** Neither. */
        Other,
    }

    /** True when [input] starts with a JPEG, PNG or WebP signature (never for a GIF). */
    fun matches(input: InputStream): Boolean = of(input) == Kind.Photo

    /** True when [input] starts with a GIF87a or GIF89a signature. */
    fun isGif(input: InputStream): Boolean = of(input) == Kind.Gif

    /** True when [bytes] (a decrypted attachment, MSGR-5.14-ANDROID) start with a GIF87a or GIF89a signature. */
    fun isGif(bytes: ByteArray): Boolean = kindOf(bytes) == Kind.Gif

    /** The [Kind] of what [input] starts with. */
    fun of(input: InputStream): Kind = kindOf(head(input))

    private fun kindOf(head: ByteArray): Kind = when {
        at(head, 0, GIF87A) || at(head, 0, GIF89A) -> Kind.Gif
        at(head, 0, JPEG) || at(head, 0, PNG) || (at(head, 0, RIFF) && at(head, WEBP_OFFSET, WEBP)) -> Kind.Photo
        else -> Kind.Other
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
    private val GIF87A = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val GIF89A = "GIF89a".toByteArray(Charsets.US_ASCII)
}
