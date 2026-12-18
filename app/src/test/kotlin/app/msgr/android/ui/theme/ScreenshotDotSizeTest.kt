package app.msgr.android.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-33.6-ANDROID: the warning dot is 25 % of the avatar's diameter and never below 8dp, ringed by 2dp. */
class ScreenshotDotSizeTest {
    @Test
    fun `a quarter of the avatar, so 48dp gives 12dp and 40dp gives 10dp`() {
        assertEquals(12.dp, ScreenshotDot.diameter(48.dp), "dot on the 48dp chat-list avatar")
        assertEquals(10.dp, ScreenshotDot.diameter(40.dp), "dot on the 40dp header tile")
        assertEquals(17.dp, ScreenshotDot.diameter(68.dp), "dot on the 68dp tile")
    }

    @Test
    fun `never below 8dp, however small the tile`() {
        assertEquals(8.dp, ScreenshotDot.diameter(24.dp), "24dp tile: a quarter is 6dp")
        assertEquals(8.dp, ScreenshotDot.diameter(32.dp), "32dp tile: a quarter is exactly 8dp")
        assertEquals(8.dp, ScreenshotDot.diameter(16.dp), "16dp tile")
    }

    @Test
    fun `the node that carries the description is the dot plus a 2dp ring on each side`() {
        assertEquals(16.dp, ScreenshotDot.outer(48.dp), "48dp avatar: 12dp dot and two 2dp rings")
        assertEquals(12.dp, ScreenshotDot.outer(24.dp), "24dp avatar: the 8dp floor and two 2dp rings")
    }
}
