package app.msgr.android.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class StoryPlaintextCursorTest {
    private val bytes = ByteArray(200_000) { (it % 251).toByte() }

    private inner class Source {
        var opens = 0
        var bytesRead = 0L
        val streams = mutableListOf<Tracked>()

        fun open(): Tracked = Tracked().also {
            opens++
            streams += it
        }

        inner class Tracked : ByteArrayInputStream(bytes) {
            var closed = false

            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
                if (it > 0) bytesRead += it
            }

            override fun close() {
                closed = true
            }
        }
    }

    @Test
    fun `a forward reopen continues the parked stream instead of decrypting from byte 0`() {
        val source = Source()
        val cursor = StoryPlaintextCursor(source::open)

        val first = cursor.take(0)
        first.read(ByteArray(1_000))
        cursor.park(first, 1_000)
        val second = cursor.take(150_000)

        assertEquals(1, source.opens, "opens")
        assertEquals(150_000L, source.bytesRead, "decrypted: 1,000 played + 149,000 skipped")
        assertEquals(bytes[150_000].toInt() and 0xFF, second.read(), "byte at the new position")
    }

    @Test
    fun `a backward reopen starts over and closes the parked stream`() {
        val source = Source()
        val cursor = StoryPlaintextCursor(source::open)

        val first = cursor.take(100_000)
        cursor.park(first, 100_000)
        val second = cursor.take(10)

        assertEquals(2, source.opens, "opens")
        assertTrue(source.streams[0].closed, "the parked stream behind the target was not closed")
        assertEquals(bytes[10].toInt() and 0xFF, second.read(), "byte at the new position")
    }

    @Test
    fun `closing the cursor closes the parked stream and any stream parked after it`() {
        val source = Source()
        val cursor = StoryPlaintextCursor(source::open)
        cursor.park(cursor.take(0), 0)

        cursor.close()
        val late = source.open()
        cursor.park(late, 0)

        assertTrue(source.streams[0].closed, "parked stream left open by close")
        assertTrue(late.closed, "a stream parked after close was kept")
    }
}
