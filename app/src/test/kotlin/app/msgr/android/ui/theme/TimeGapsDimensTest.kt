package app.msgr.android.ui.theme

import app.msgr.core.conversation.TimeGap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.262-ANDROID: the sizes of MSGR-34.1's time gaps are TimeGapsDimens.kt's alone. :core's TimeGap used to hold
 * 12 and 20 itself while that file's header said it was the only place the values live. Pure JVM, like
 * StoriesRingTokensTest: the tokens are Dp values read without a device, so a changed token is red here.
 */
class TimeGapsDimensTest {
    @Test
    fun `the default gap is the list's own message gap`() {
        val actual = MsgrDimens.timeGapAbove(TimeGap.Default)
        assertEquals(MsgrDimens.messageGap, actual, "Default gave $actual, messageGap is ${MsgrDimens.messageGap}")
        assertEquals(10f, actual.value, "the list's default gap dp")
    }

    @Test
    fun `a wide gap is 12 dp`() {
        val actual = MsgrDimens.timeGapAbove(TimeGap.Wide)
        assertEquals(12f, actual.value, "Wide gave $actual")
        assertEquals(MsgrDimens.timeGapWide, actual, "Wide is the timeGapWide token")
    }

    @Test
    fun `a labelled gap is 20 dp`() {
        val actual = MsgrDimens.timeGapAbove(TimeGap.Labelled)
        assertEquals(20f, actual.value, "Labelled gave $actual")
        assertEquals(MsgrDimens.timeGapLabelled, actual, "Labelled is the timeGapLabelled token")
    }
}
