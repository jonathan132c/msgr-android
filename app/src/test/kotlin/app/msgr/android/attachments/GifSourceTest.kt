package app.msgr.android.attachments

import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.content.AttachmentPointer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * MSGR-11.68-ANDROID (review nit on MSGR-5.14, PrepareRoute.kt:28): the source AttachmentRuntime.prepare uploads for
 * a picked GIF. Before this fix it was the picked bytes unchanged, so a GIF's comment and XMP blocks reached the
 * recipient; now the bytes the uploader reads are the GIF without them, still image/gif, frames intact.
 */
class GifSourceTest {
    private class Picked(
        private val bytes: ByteArray,
    ) : AttachmentSource {
        override val size: Long get() = bytes.size.toLong()
        override val contentType: String = "application/octet-stream"
        override val fileName: String? = "funny.gif"

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private fun AttachmentSource.readAll(): ByteArray {
        val out = ByteArrayOutputStream()
        open().use { it.copyTo(out) }
        return out.toByteArray()
    }

    @Test
    fun `a picked GIF's comment and XMP blocks are not in the bytes that are uploaded`() {
        val source = GifSource.of(Picked(WITH_METADATA))

        val sent = source.readAll()
        val text = String(sent, Charsets.ISO_8859_1)

        assertTrue(!text.contains("XMP DataXMP"), "XMP application extension uploaded: ${sent.size} bytes")
        assertTrue(!text.contains("secret-location"), "XMP packet uploaded")
        assertTrue(!text.contains("taken at home"), "comment uploaded")
        assertArrayEquals(CLEAN, sent, "uploaded bytes are the GIF without its metadata")
        assertEquals(AttachmentPointer.GIF_CONTENT_TYPE, source.contentType, "sent as image/gif")
    }

    @Test
    fun `a clean GIF is uploaded byte for byte, and every open reads the same bytes`() {
        val source = GifSource.of(Picked(CLEAN))

        assertArrayEquals(CLEAN, source.readAll(), "first read")
        assertArrayEquals(CLEAN, source.readAll(), "second read (the uploader may open twice)")
        assertEquals("funny.gif", source.fileName, "file name kept")
    }

    private companion object {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

        fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

        val HEAD = ascii("GIF89a") + bytes(1, 0, 1, 0, 0x80, 0, 0) + bytes(0, 0, 0, 0xFF, 0xFF, 0xFF)
        val LOOP = bytes(0x21, 0xFF, 11) + ascii("NETSCAPE2.0") + bytes(3, 1, 0, 0, 0)
        val CONTROL = bytes(0x21, 0xF9, 4, 0x04, 10, 0, 0, 0)
        val FRAME = bytes(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0) + bytes(2, 2, 0x44, 0x01, 0)
        val COMMENT = bytes(0x21, 0xFE, 13) + ascii("taken at home") + bytes(0)
        val XMP =
            bytes(0x21, 0xFF, 11) + ascii("XMP DataXMP") + bytes(30) + ascii("<x:xmpmeta secret-location=1/>") +
                bytes(0)
        val CLEAN = HEAD + LOOP + CONTROL + FRAME + CONTROL + FRAME + bytes(0x3B)
        val WITH_METADATA = HEAD + COMMENT + LOOP + XMP + CONTROL + FRAME + COMMENT + CONTROL + FRAME + bytes(0x3B)
    }
}
