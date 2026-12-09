package app.msgr.android.ui.theme

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-33.6-ANDROID: the warning dot's size rule — a filled circle 25 % of the avatar's diameter and never under 8 dp,
 * with a 2 dp ring. Pure, so no emulator; the drawn dot, its position and its colours are ScreenshotWarningDotTest's.
 */
class ScreenshotWarningDotSizeTest {
    @Test
    fun `the fill is a quarter of the avatar, and never under 8dp`() {
        val sizes = listOf(64.dp, 56.dp, 48.dp, 40.dp, 36.dp, 32.dp, 28.dp, 24.dp, 16.dp)

        val fills = sizes.map { MsgrDimens.screenshotDotSizeOn(it).value }

        assertEquals(listOf(16f, 14f, 12f, 10f, 9f, 8f, 8f, 8f, 8f), fills, "fills for $sizes")
    }

    @Test
    fun `the tokens are the ticket's 25 percent, 8dp minimum and 2dp ring`() {
        assertEquals(0.25f, MsgrDimens.screenshotDotRatio, "ratio")
        assertEquals(8.dp, MsgrDimens.screenshotDotMin, "minimum fill")
        assertEquals(2.dp, MsgrDimens.screenshotDotRing, "ring")
    }
}
