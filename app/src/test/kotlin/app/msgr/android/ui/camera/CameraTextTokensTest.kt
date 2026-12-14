package app.msgr.android.ui.camera

import app.msgr.android.ui.theme.CameraSendDimens
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-11.264-ANDROID nit 1: the Add text field is the message field's pill, so its height, radius, padding, ink and
 * hint are the message field's tokens (references, not copies); only its text style stays the display face.
 */
class CameraTextTokensTest {
    @Test
    fun `the text field's pill tokens are the message field's`() {
        assertAll(
            { assertEquals(CameraSendDimens.fieldHeight, CameraSendDimens.textFieldHeight, "height") },
            { assertEquals(CameraSendDimens.fieldRadius, CameraSendDimens.textFieldRadius, "radius") },
            { assertEquals(CameraSendDimens.fieldPadding, CameraSendDimens.textFieldPadding, "padding") },
            { assertEquals(CameraSendDimens.fieldInk, CameraSendDimens.textInk, "ink") },
            { assertEquals(CameraSendDimens.fieldHint, CameraSendDimens.textHint, "hint") },
        )
    }

    @Test
    fun `the text field keeps the display face, not the message field's body face`() {
        assertNotEquals(CameraSendDimens.fieldStyle, CameraSendDimens.textFieldStyle, "the face differs on purpose")
    }

    @Test
    fun `the text item's accessibility node is padded to the 44dp minimum target`() {
        assertEquals(44f, CameraSendDimens.textItemMinTarget.value, 0f, "minimum target")
    }
}
