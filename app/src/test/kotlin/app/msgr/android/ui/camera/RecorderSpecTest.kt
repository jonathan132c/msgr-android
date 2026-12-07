package app.msgr.android.ui.camera

import android.app.Application
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.CaptureStore.Companion.copyCapped
import app.msgr.core.camera.VideoSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * MSGR-31.5-ANDROID AC6: the Recorder the camera binds is configured at most FHD (Quality.FHD preferred, only lower
 * qualities as the fallback) with a target bitrate of at most 10 Mbit/s, read back from the built Recorder; and the
 * capture store's video cap (100 MiB) refuses one byte over its limit. Robolectric so CameraX's Recorder can be built
 * on the JVM; no camera is opened.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecorderSpecTest {
    @Test
    fun theBuiltRecorderIsAtMostFhdAtAtMostTenMegabitsPerSecond() {
        val recorder = RecorderConfig.recorder()

        assertSame("quality selector", RecorderConfig.selector, recorder.qualitySelector)
        assertEquals("preferred quality", Quality.FHD, RecorderConfig.preferred)
        assertEquals("fallback only below FHD", FallbackStrategy.lowerQualityThan(Quality.FHD), RecorderConfig.fallback)
        val bitrate = recorder.targetVideoEncodingBitRate
        assertTrue("target bitrate $bitrate at most 10 Mbit/s", bitrate in 1..VideoSpec.MAX_BITRATE)
        assertTrue("spec admits the configuration", VideoSpec.admits(VideoSpec.MAX_HEIGHT, bitrate))
    }

    @Test
    fun theRecorderItselfStopsUnderTheVideoCapAndAtTheOneMinuteLimit() {
        val options = RecorderConfig.outputOptions(File("clip.mp4"))

        assertEquals("recorder duration limit", VideoSpec.LIMIT_MS, options.durationLimitMillis)
        assertEquals("recorder size limit", RecorderConfig.FILE_SIZE_LIMIT_BYTES, options.fileSizeLimit)
        assertTrue("size limit under the store's cap", options.fileSizeLimit in 1 until CaptureStore.VIDEO_MAX_BYTES)
    }

    @Test
    fun aSixtySecondClipAtTheSpecFitsUnderTheVideoCap() {
        val bytes = VideoSpec.LIMIT_MS / MS_PER_S * VideoSpec.TARGET_BITRATE / BITS_PER_BYTE

        assertTrue("60 s at the target bitrate = $bytes bytes", bytes < CaptureStore.VIDEO_MAX_BYTES)
        assertEquals("video cap", 100L * 1024 * 1024, CaptureStore.VIDEO_MAX_BYTES)
    }

    @Test
    fun theStreamingCapCopiesExactlyItsLimitAndRefusesOneByteMore() {
        val limit = 10L
        val out = ByteArrayOutputStream()
        ByteArrayInputStream(ByteArray(limit.toInt())).copyCapped(out, limit)
        assertEquals("copied bytes", limit.toInt(), out.size())

        assertThrows(IOException::class.java) {
            ByteArrayInputStream(ByteArray(limit.toInt() + 1)).copyCapped(ByteArrayOutputStream(), limit)
        }
    }

    private companion object {
        const val MS_PER_S = 1_000L
        const val BITS_PER_BYTE = 8L
    }
}
