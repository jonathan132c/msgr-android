package app.msgr.android.ui.camera

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle

/**
 * What differs between the options row's two pill toggles (MSGR-11.254-ANDROID): the fill's [shape], the glyph's
 * [glyphStyle], the [frame] that sizes the box (applied before the fill) and the [inner] modifier applied after
 * the test tag (the HD pill's side padding). [Modifier] is the identity element of `then`, so an empty one leaves
 * the chain as if it were absent.
 */
internal class CameraPillLook(
    val shape: Shape,
    val glyphStyle: TextStyle,
    val frame: Modifier,
    val inner: Modifier = Modifier,
)
