package app.msgr.android.ui.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.roundToInt

/**
 * MSGR-27.20-ANDROID: the gap between the header's adjacent top-right action buttons is one third of the 8 dp
 * [MsgrDimens.conversationHeaderGap], rounded to a whole dp, and nothing else in the header's geometry moved. Pure JVM,
 * like TimeGapsDimensTest: the tokens are Dp values read without a device, so a changed token is red here; the laid-out
 * result is measured by the instrumented ConversationHeaderActionGapTest.
 */
class ConversationHeaderDimensTest {
    @Test
    fun `the action gap is a third of the 8 dp header gap, rounded`() {
        val actual = MsgrDimens.conversationHeaderActionGap
        assertEquals(3f, actual.value, "conversationHeaderActionGap was $actual, expected 3.0dp")
        val third = (8f / 3f).roundToInt().toFloat()
        assertEquals(third, actual.value, "conversationHeaderActionGap was $actual, a third of 8dp rounds to $third")
    }

    @Test
    fun `the rest of the header's geometry is unchanged`() {
        assertEquals(8f, MsgrDimens.conversationHeaderGap.value, "conversationHeaderGap")
        assertEquals(8f, MsgrDimens.conversationHeaderPadding.value, "conversationHeaderPadding")
        assertEquals(56f, MsgrDimens.conversationHeaderHeight.value, "conversationHeaderHeight")
        assertEquals(44f, MsgrDimens.headerButtonSize.value, "headerButtonSize")
        assertEquals(22f, MsgrDimens.conversationGlyphSize.value, "conversationGlyphSize")
    }
}
