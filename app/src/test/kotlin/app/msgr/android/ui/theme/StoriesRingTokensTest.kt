package app.msgr.android.ui.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.248-ANDROID: the active own-story ring is the New-row ring, by construction. MSGR-23.18's KDoc called it "the
 * same solid 2.5 dp accent as the artboard's New-row ring" while a second private constant held the number, so nothing
 * tied the two together. Pure JVM, like MonochromeTokensTest: the tokens are Dp values read without a device.
 */
class StoriesRingTokensTest {
    @Test
    fun `the active own-story ring is the New-row ring token`() {
        val newRing = MsgrDimens.storiesNewRing.value
        val activeRing = MsgrDimens.storiesActiveRing.value
        assertEquals(newRing, activeRing, "active ring $activeRing dp vs New-row ring $newRing dp")
    }

    @Test
    fun `both solid rings stay the artboard's 2_5 dp`() {
        assertEquals(2.5f, MsgrDimens.storiesNewRing.value, "New-row ring dp")
        assertEquals(2.5f, MsgrDimens.storiesActiveRing.value, "active ring dp")
    }
}
