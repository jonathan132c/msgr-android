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

    // MSGR-11.184-ANDROID: the presized buffer is returned as is when the input ends at [expected]; every other length
    // keeps the same contract (all bytes up to the cap, null past it).

    @Test
    fun `input ending exactly at expected is read whole`() {
        val data = bytes(10_000)
        val read = StoryPhotoBytes.read(ByteArrayInputStream(data), maxBytes = 20_000, expected = 10_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
    }

    @Test
    fun `input shorter than expected is read whole at its own length`() {
        val data = bytes(6_000)
        val read = StoryPhotoBytes.read(ByteArrayInputStream(data), maxBytes = 20_000, expected = 10_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
    }

    @Test
    fun `input longer than expected but within the cap is read whole`() {
        val data = bytes(150_001)
        val read = StoryPhotoBytes.read(ByteArrayInputStream(data), maxBytes = 200_000, expected = 10_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
    }

    @Test
    fun `no expected size still reads everything within the cap`() {
        val data = bytes(70_000)
        val read = StoryPhotoBytes.read(ByteArrayInputStream(data), maxBytes = 100_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
    }

    @Test
    fun `empty input with an expected size is an empty array`() {
        val read = StoryPhotoBytes.read(ByteArrayInputStream(ByteArray(0)), maxBytes = 1_000, expected = 500)
        assertArrayEquals(ByteArray(0), read, "read ${read?.size} bytes")
    }

    @Test
    fun `expected at the cap reads exactly the cap and refuses one byte more`() {
        val exact = bytes(1_000)
        assertArrayEquals(exact, StoryPhotoBytes.read(ByteArrayInputStream(exact), maxBytes = 1_000, expected = 1_000))
        val over = Counting(bytes(1_000_000))
        val read = StoryPhotoBytes.read(over, maxBytes = 1_000, expected = 1_000)
        assertNull(read, "read ${read?.size} bytes past a 1,000-byte cap")
        assertTrue(over.bytesRead < 1_000_000, "consumed ${over.bytesRead} of 1,000,000 bytes")
    }

    @Test
    fun `expected above the cap is clamped and input past the cap is refused`() {
        val read = StoryPhotoBytes.read(ByteArrayInputStream(bytes(1_001)), maxBytes = 1_000, expected = 5_000)
        assertNull(read, "read ${read?.size} bytes")
    }

    @Test
    fun `short reads from the stream are assembled in order`() {
        val data = bytes(9_999)
        val trickle = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 7))
        }
        val read = StoryPhotoBytes.read(trickle, maxBytes = 20_000, expected = 4_000)
        assertArrayEquals(data, read, "read ${read?.size} bytes")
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
