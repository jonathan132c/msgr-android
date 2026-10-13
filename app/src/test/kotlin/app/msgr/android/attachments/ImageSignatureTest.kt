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
}
