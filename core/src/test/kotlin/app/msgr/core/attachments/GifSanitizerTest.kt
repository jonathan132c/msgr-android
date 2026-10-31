package app.msgr.core.attachments

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * MSGR-11.68-ANDROID (review nit on MSGR-5.14): a sent GIF's comment and XMP/other application blocks are dropped by a
 * structural copy, while every frame, its timing and the loop count stay byte for byte. Hand-built GIF89a fixtures, so
 * each block is visible in the test.
 */
class GifSanitizerTest {
    private fun stripped(gif: ByteArray): ByteArray = GifSanitizer.strip(ByteArrayInputStream(gif)).use { it.readAll() }

    @Test
    fun `a clean animated GIF passes through byte-identical`() {
        val gif = Gifs.clean()

        val out = stripped(gif)

        assertArrayEquals(gif, out, "clean GIF changed: ${gif.size} -> ${out.size} bytes")
    }

    @Test
    fun `comment and XMP blocks are dropped, frames and looping are kept`() {
        val gif = Gifs.withMetadata()

        val out = stripped(gif)

        assertTrue(!out.containsAscii(Gifs.XMP_ID), "XMP application extension survived: ${out.size} bytes")
        assertTrue(!out.containsAscii(Gifs.XMP_PAYLOAD), "XMP payload survived")
        assertTrue(!out.containsAscii(Gifs.COMMENT), "comment survived")
        assertTrue(!out.containsAscii(Gifs.ICC_ID), "other application extension survived")
        assertArrayEquals(Gifs.clean(), out, "the metadata-bearing GIF minus its metadata is the clean GIF")
    }

    @Test
    fun `local color tables, plain text and data after the trailer are handled`() {
        val gif = Gifs.withLocalTableAndTail()

        val out = stripped(gif)

        assertArrayEquals(Gifs.withLocalTable(), out, "local table / plain text copied, tail dropped")
    }

    @Test
    fun `a GIF without a trailer gets one`() {
        val gif = Gifs.clean().copyOf(Gifs.clean().size - 1)

        val out = stripped(gif)

        assertArrayEquals(Gifs.clean(), out, "trailer appended")
    }

    @Test
    fun `bytes that are not a GIF or end inside a block are refused, never passed through`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10, 0, 0, 0, 0, 0, 0, 0)
        val truncated = Gifs.withMetadata().copyOf(40)
        val badBlock = Gifs.clean().copyOf(Gifs.clean().size - 1) + byteArrayOf(0x42)

        assertThrows<IOException>("a JPEG") { stripped(jpeg) }
        assertThrows<IOException>("cut inside a block") { stripped(truncated) }
        assertThrows<IOException>("unknown block 0x42") { stripped(badBlock) }
    }

    @Test
    fun `closing the stripped stream closes the source`() {
        var closed = false
        val source =
            object : InputStream() {
                private val inner = ByteArrayInputStream(Gifs.clean())

                override fun read(): Int = inner.read()

                override fun close() {
                    closed = true
                }
            }

        GifSanitizer.strip(source).close()

        assertEquals(true, closed, "source closed")
    }
}

private fun InputStream.readAll(): ByteArray {
    val out = ByteArrayOutputStream()
    copyTo(out)
    return out.toByteArray()
}

private fun ByteArray.containsAscii(text: String): Boolean = String(this, Charsets.ISO_8859_1).contains(text)

/** Hand-built GIF89a byte fixtures: two 1x1 frames, a 2-colour global table, a NETSCAPE loop block. */
internal object Gifs {
    const val XMP_ID = "XMP DataXMP"
    const val XMP_PAYLOAD = "<x:xmpmeta secret-location=\"52.52,13.40\"/>"
    const val COMMENT = "taken at home"
    const val ICC_ID = "ICCRGBG1012"

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

    private val header = ascii("GIF89a")

    // 1x1 screen, global color table flag + size 2 colours (0x80), bg 0, aspect 0.
    private val screen = bytes(1, 0, 1, 0, 0x80, 0, 0)
    private val globalTable = bytes(0, 0, 0, 0xFF, 0xFF, 0xFF)
    private val loop = bytes(0x21, 0xFF, 11) + ascii("NETSCAPE2.0") + bytes(3, 1, 0, 0, 0)
    private val control = bytes(0x21, 0xF9, 4, 0x04, 10, 0, 0, 0)

    // 1x1 image at 0,0 with no local table, LZW min code size 2, one data sub-block, terminator.
    private val frame = bytes(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0) + bytes(2, 2, 0x44, 0x01, 0)
    private val trailer = bytes(0x3B)

    private fun subBlocks(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        data.toList().chunked(255).forEach { chunk ->
            out.write(chunk.size)
            out.write(chunk.toByteArray())
        }
        out.write(0)
        return out.toByteArray()
    }

    private val comment = bytes(0x21, 0xFE) + subBlocks(ascii(COMMENT))

    // XMP's identifier, then the packet as sub-blocks (300 bytes, so it spans two of them).
    private val xmp = bytes(0x21, 0xFF, 11) + ascii(XMP_ID) + subBlocks(ascii(XMP_PAYLOAD.padEnd(300, ' ')))
    private val icc = bytes(0x21, 0xFF, 11) + ascii(ICC_ID) + subBlocks(ByteArray(20) { 7 })

    fun clean(): ByteArray = header + screen + globalTable + loop + control + frame + control + frame + trailer

    fun withMetadata(): ByteArray {
        val firstFrame = comment + loop + xmp + control + frame
        val secondFrame = icc + comment + control + frame
        return header + screen + globalTable + firstFrame + secondFrame + trailer
    }

    // A frame with a 2-colour local table (flags 0x80) and a Plain Text Extension, both of which must be copied.
    private val localFrame =
        bytes(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0x80) + bytes(0, 0, 0, 1, 1, 1) + bytes(2, 2, 0x44, 0x01, 0)
    private val plainText = bytes(0x21, 0x01, 12, 0, 0, 0, 0, 1, 0, 1, 0, 1, 1, 0, 1) + subBlocks(ascii("hi"))

    fun withLocalTable(): ByteArray = header + screen + globalTable + plainText + control + localFrame + trailer

    fun withLocalTableAndTail(): ByteArray = withLocalTable() + ascii("trailing junk after the trailer")
}
