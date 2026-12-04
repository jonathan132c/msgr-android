package app.msgr.android.ui.theme

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-11.214-ANDROID: the press-key rule a press surface follows — Enter, numpad Enter, D-pad centre and Space press
 * on their first key down and release on key up; an auto-repeated key down and every other key change nothing. Pure,
 * so no emulator; the drawn press is PressKeyFeedbackTest's.
 */
class PressKeysTest {
    @Test
    fun `each press key presses on its first key down and releases on key up`() {
        listOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar).forEach { key ->
            assertEquals(true, pressKeyChange(key, KeyEventType.KeyDown, 0), "$key down")
            assertEquals(false, pressKeyChange(key, KeyEventType.KeyUp, 0), "$key up")
        }
    }

    @Test
    fun `an auto-repeated key down does not restart the press`() {
        assertNull(pressKeyChange(Key.Enter, KeyEventType.KeyDown, 1), "first repeat")
        assertNull(pressKeyChange(Key.Spacebar, KeyEventType.KeyDown, 7), "later repeat")
    }

    @Test
    fun `other keys and event types change nothing`() {
        listOf(Key.Tab, Key.A, Key.Escape, Key.DirectionDown).forEach { key ->
            assertNull(pressKeyChange(key, KeyEventType.KeyDown, 0), "$key down")
            assertNull(pressKeyChange(key, KeyEventType.KeyUp, 0), "$key up")
        }
        assertNull(pressKeyChange(Key.Enter, KeyEventType.Unknown, 0), "unknown type")
    }
}
