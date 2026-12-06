package app.msgr.android.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** MSGR-31.3-ANDROID AC5's handler: a capture left in the cache directory by a killed process is deleted at start. */
class CaptureStoreSweepTest {
    @TempDir
    lateinit var cacheDir: File

    private val captures get() = File(cacheDir, CaptureStore.DIR)

    @Test
    fun `every leftover capture is deleted, even one that would not decrypt`() {
        captures.mkdirs()
        // The sweep lists the directory; it never opens a file, so plain garbage goes as surely as a real capture.
        val garbage = File(captures, "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val other = File(captures, "stray.partial").apply { writeBytes(byteArrayOf(4)) }

        val deleted = CaptureStore.sweepStale(captures)

        assertEquals(2, deleted, "files the sweep reported deleted")
        assertEquals(false, garbage.exists(), "undecryptable capture still on disk")
        assertEquals(false, other.exists(), "stray file still on disk")
        assertEquals(emptyList<String>(), captures.list().orEmpty().toList(), "capture directory contents")
    }

    @Test
    fun `nothing outside the capture directory is touched`() {
        captures.mkdirs()
        val neighbour = File(cacheDir, "attachments-download").apply { writeBytes(byteArrayOf(9)) }

        CaptureStore.sweepStale(captures)

        assertEquals(true, neighbour.exists(), "sweep deleted a file beside the capture directory")
    }

    @Test
    fun `a missing or empty capture directory is nothing to sweep`() {
        assertEquals(0, CaptureStore.sweepStale(captures), "missing directory")
        captures.mkdirs()
        assertEquals(0, CaptureStore.sweepStale(captures), "empty directory")
    }
}
