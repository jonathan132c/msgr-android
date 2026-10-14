package app.msgr.android.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** A plaintext recording left by a killed process is deleted at process start, not at the next hold (MSGR-11.22). */
class VoiceRecorderSweepTest {
    @TempDir
    lateinit var noBackupDir: File

    @Test
    fun `a stale recording is deleted and nothing else in the directory is touched`() {
        val stale = File(noBackupDir, "rec.tmp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val other = File(noBackupDir, "other.bin").apply { writeBytes(byteArrayOf(4)) }

        val swept = VoiceRecorder.sweepStale(noBackupDir)

        assertEquals(true, swept, "sweep reported nothing deleted")
        assertEquals(false, stale.exists(), "stale recording still on disk")
        assertEquals(true, other.exists(), "sweep deleted an unrelated file")
    }

    @Test
    fun `no recording means nothing to sweep`() {
        assertEquals(false, VoiceRecorder.sweepStale(noBackupDir), "sweep reported a deletion with no recording")
    }
}
