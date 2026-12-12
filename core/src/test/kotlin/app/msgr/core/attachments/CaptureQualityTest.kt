package app.msgr.core.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-31.7-ANDROID: HD on keeps the clip's own size, HD off is MSGR-31.19's 1280x720. */
class CaptureQualityTest {
    @Test
    fun `hd maps to Original and not hd to Standard`() {
        assertEquals(CaptureQuality.Original, CaptureQuality.of(true), "quality for hd on")
        assertEquals(CaptureQuality.Standard, CaptureQuality.of(false), "quality for hd off")
    }

    @Test
    fun `Original keeps a 1920x1080 clip and a portrait one at their size`() {
        assertNull(CaptureQuality.Original.videoTarget(1920, 1080), "landscape FHD target")
        assertNull(CaptureQuality.Original.videoTarget(1080, 1920), "portrait FHD target")
        assertNull(CaptureQuality.Original.videoTarget(3840, 2160), "4K target")
    }

    @Test
    fun `Standard fits a 1920x1080 clip to 1280x720 and leaves one that already fits`() {
        assertEquals(VideoSize(1280, 720), CaptureQuality.Standard.videoTarget(1920, 1080), "landscape FHD target")
        assertEquals(VideoSize(720, 1280), CaptureQuality.Standard.videoTarget(1080, 1920), "portrait FHD target")
        assertNull(CaptureQuality.Standard.videoTarget(1280, 720), "a clip already at the standard size")
    }
}
