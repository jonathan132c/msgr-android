package app.msgr.android.attachments

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * MSGR-31.5-ANDROID review nit: [CaptureStore.videoTemp] is a path only — the recorder's start (main thread) does no
 * disk I/O; the directory is created off the main thread before the camera's controls exist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CaptureStoreVideoTempTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val tempDir get() = File(app.noBackupFilesDir, CaptureStore.VIDEO_TEMP_DIR)

    @Test
    fun videoTempIsAPathAndCreatesNothing() {
        tempDir.deleteRecursively()

        val temp = CaptureStore(app).videoTemp(ID)

        assertEquals("temp file's directory", tempDir, temp.parentFile)
        assertFalse("videoTemp created its directory", tempDir.exists())
    }

    @Test
    fun prepareVideoTempCreatesTheDirectory() {
        tempDir.deleteRecursively()

        CaptureStore.prepareVideoTemp(app)

        assertTrue("temp directory after prepare", tempDir.isDirectory)
    }

    private companion object {
        const val ID = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"
    }
}
