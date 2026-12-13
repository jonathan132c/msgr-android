package app.msgr.android.attachments

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * MSGR-31.19-ANDROID: the send's re-mux output ([CaptureStore.sendTemp]) is the third short-lived plaintext file, so it
 * must live where the other two do (app-private noBackupFilesDir/captures-rec), be a path only, go with the capture
 * when it is deleted, and be swept at process start if a killed process left it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CaptureStoreSendTempTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val tempDir get() = File(app.noBackupFilesDir, CaptureStore.VIDEO_TEMP_DIR)

    @Test
    fun `sendTemp is a path under captures-rec named for the capture and creates nothing`() {
        tempDir.deleteRecursively()

        val temp = CaptureStore(app).sendTemp(ID)

        assertEquals("directory", tempDir, temp.parentFile)
        assertEquals("name", "$ID.send.mp4", temp.name)
        assertFalse("sendTemp created its directory", tempDir.exists())
    }

    @Test
    fun `an id that is not a capture id is refused`() {
        assertThrows(IllegalArgumentException::class.java) { CaptureStore(app).sendTemp("../escape") }
    }

    @Test
    fun `delete removes the recorder temp and the send temp with the capture`() {
        tempDir.mkdirs()
        val recorder = File(tempDir, "$ID.mp4").also { it.writeText("rec") }
        val send = CaptureStore(app).sendTemp(ID).also { it.writeText("send") }
        val other = File(tempDir, "$OTHER.send.mp4").also { it.writeText("other capture") }

        CaptureStore(app).delete(ID)

        assertFalse("recorder temp left", recorder.exists())
        assertFalse("send temp left", send.exists())
        assertTrue("another capture's send temp was deleted", other.exists())
    }

    @Test
    fun `the process-start sweep removes a send temp a killed process left`() {
        tempDir.mkdirs()
        val left = CaptureStore(app).sendTemp(ID).also { it.writeText("left behind") }

        CaptureStore.sweepStale(app)

        assertFalse("send temp survived the sweep", left.exists())
    }

    private companion object {
        const val ID = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"
        const val OTHER = "1c7c9b6f-4b9a-4b73-8d1f-7a1a4c3e9f55"
    }
}
