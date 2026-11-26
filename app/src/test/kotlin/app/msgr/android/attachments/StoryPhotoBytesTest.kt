package app.msgr.android.attachments

import app.msgr.core.content.AttachmentPointer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class StoryPhotoBytesTest {
    private class Counting(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var bytesRead = 0L

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it > 0) bytesRead += it
        }
    }

    private fun bytes(n: Int) = ByteArray(n) { (it % 251).toByte() }

    @Test
    fun `exactly the cap is read whole`() {
        val data = bytes(1_000)
        val read = StoryPhotoBytes.read(ByteArrayInputStream(data), maxBytes = 1_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
    }

    @Test
    fun `one byte over the cap is refused without reading the rest`() {
        val input = Counting(bytes(1_000_000))
        val read = StoryPhotoBytes.read(input, maxBytes = 1_000)
        assertNull(read, "read ${read?.size} bytes past a 1,000-byte cap")
        assertTrue(input.bytesRead < 1_000_000, "consumed ${input.bytesRead} of 1,000,000 bytes")
    }

    @Test
    fun `cap plus one is refused`() {
        val read = StoryPhotoBytes.read(ByteArrayInputStream(bytes(1_001)), maxBytes = 1_000)
        assertNull(read, "read ${read?.size} bytes")
    }

    @Test
    fun `running out of memory while reading is null, not an Error past guarded`() {
        val input = object : InputStream() {
            override fun read(): Int = throw OutOfMemoryError("simulated")

            override fun read(b: ByteArray, off: Int, len: Int): Int = throw OutOfMemoryError("simulated")
        }
        val read = StoryPhotoBytes.read(input, maxBytes = 1_000)
        assertNull(read, "read ${read?.size} bytes")
    }

    @Test
    fun `the photo cap is the GIF cap`() {
        assertEquals(AttachmentPointer.MAX_GIF_BYTES, StoryPhotoBytes.MAX_BYTES, "cap ${StoryPhotoBytes.MAX_BYTES}")
    }
}
