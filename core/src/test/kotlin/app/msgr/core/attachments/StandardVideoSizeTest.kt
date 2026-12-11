package app.msgr.core.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** MSGR-31.19-ANDROID task 8: a camera clip leaves at the standard size, 1280x720 at most, either way it is coded. */
class StandardVideoSizeTest {
    @Test
    fun `a 1080p clip is scaled to 1280x720 in either orientation`() {
        assertEquals(VideoSize(1280, 720), StandardVideoSize.fit(1920, 1080), "landscape 1080p")
        assertEquals(VideoSize(720, 1280), StandardVideoSize.fit(1080, 1920), "portrait 1080p")
    }

    @Test
    fun `a clip already within the standard size is not scaled`() {
        assertNull(StandardVideoSize.fit(1280, 720), "exactly 720p")
        assertNull(StandardVideoSize.fit(720, 1280), "portrait 720p")
        assertNull(StandardVideoSize.fit(640, 480), "VGA")
        assertNull(StandardVideoSize.fit(64, 64), "a tiny clip")
    }

    @Test
    fun `the aspect ratio is kept and the short edge decides a 4 by 3 clip`() {
        assertEquals(VideoSize(960, 720), StandardVideoSize.fit(1440, 1080), "4:3")
        assertEquals(VideoSize(720, 720), StandardVideoSize.fit(1080, 1080), "square")
    }

    @Test
    fun `both edges come out even and never past the bounds`() {
        val size = checkNotNull(StandardVideoSize.fit(1921, 1081)) { "1921x1081 must scale" }
        assertEquals(0, size.width % 2, "width $size")
        assertEquals(0, size.height % 2, "height $size")
        val inside = size.width <= StandardVideoSize.LONG_EDGE && size.height <= StandardVideoSize.SHORT_EDGE
        assertTrue(inside, "bounds $size")
    }

    @Test
    fun `a size with no pixels is refused`() {
        assertThrows<IllegalArgumentException> { StandardVideoSize.fit(0, 720) }
    }
}
