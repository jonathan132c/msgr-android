package app.msgr.android.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

/** A photo is recognised by its bytes, so a provider's wrong MIME type cannot skip the metadata strip. */
class ImageSignatureTest {
    private fun matches(bytes: ByteArray) = ImageSignature.matches(ByteArrayInputStream(bytes))

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `JPEG, PNG and WebP heads match`() {
        val heads =
            mapOf(
                "jpeg" to bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 0),
                "png" to bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A),
                "webp" to "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.US_ASCII),
            )

        heads.forEach { (name, head) -> assertEquals(true, matches(head), "$name head") }
    }

    @Test
    fun `other files, a RIFF that is not WebP and short streams do not match`() {
        val heads =
            mapOf(
                "pdf" to "%PDF-1.7".toByteArray(Charsets.US_ASCII),
                "mp4" to bytes(0, 0, 0, 0x18, 'f'.code, 't'.code, 'y'.code, 'p'.code),
                "wav" to "RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.US_ASCII),
                "short" to bytes(0xFF, 0xD8),
                "empty" to ByteArray(0),
            )

        heads.forEach { (name, head) -> assertEquals(false, matches(head), "$name head") }
    }

    /** MSGR-5.14-ANDROID: a GIF is its own kind, so it is never re-encoded into a still JPEG. */
    @Test
    fun `GIF87a and GIF89a heads are GIFs, not photos`() {
        val heads =
            mapOf(
                "gif87a" to "GIF87a\u0001\u0000\u0001\u0000".toByteArray(Charsets.US_ASCII),
                "gif89a" to "GIF89a\u0001\u0000\u0001\u0000".toByteArray(Charsets.US_ASCII),
                "gif89a, signature only" to "GIF89a".toByteArray(Charsets.US_ASCII),
            )

        heads.forEach { (name, head) ->
            assertEquals(ImageSignature.Kind.Gif, ImageSignature.of(ByteArrayInputStream(head)), "$name kind")
            assertEquals(true, ImageSignature.isGif(ByteArrayInputStream(head)), "$name isGif(stream)")
            assertEquals(true, ImageSignature.isGif(head), "$name isGif(bytes)")
            assertEquals(false, matches(head), "$name matches as a photo")
        }
    }

    @Test
    fun `truncated, misspelt and other heads are not GIFs`() {
        val heads =
            mapOf(
                "truncated" to "GIF89".toByteArray(Charsets.US_ASCII),
                "unknown version" to "GIF90a".toByteArray(Charsets.US_ASCII),
                "lower case" to "gif89a".toByteArray(Charsets.US_ASCII),
                "jpeg" to bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 0),
                "garbage" to bytes(0x00, 0x13, 0x37, 0x42, 0x99, 0xFE),
                "empty" to ByteArray(0),
            )

        heads.forEach { (name, head) -> assertEquals(false, ImageSignature.isGif(head), "$name isGif") }
        val kind = { name: String -> ImageSignature.of(ByteArrayInputStream(heads.getValue(name))) }
        assertEquals(ImageSignature.Kind.Photo, kind("jpeg"), "jpeg kind")
        assertEquals(ImageSignature.Kind.Other, kind("garbage"), "garbage kind")
    }
}
