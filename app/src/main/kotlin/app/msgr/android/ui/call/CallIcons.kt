package app.msgr.android.ui.call

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The call screen's glyphs (MSGR-8.2-ANDROID), transcribed from the Call artboard's SVGs (24-unit viewport) in the
 * style of ConversationIcons: drawn black and tinted by the Icon. The microphone-off, camera-on and the answer and
 * decline handsets are the artboard's own strokes with the slash added or removed, in the same style.
 */
internal object CallIcons {
    /** Header: Minimize call (the artboard's chevron down). */
    val minimize: ImageVector = stroke("minimize", MsgrDimens.callGlyphSize, STROKE, "M5 9l7 7 7-7")

    /** The status line's lock (2.2-unit stroke). */
    val lock: ImageVector =
        stroke(
            "lock",
            MsgrDimens.callStatusGlyphSize,
            LOCK_STROKE,
            "M7.5 10h9a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1-2.5 2.5h-9A2.5 2.5 0 0 1 5 17.5v-5A2.5 2.5 0 0 1 7.5 10z",
            "M8 10V7.5a4 4 0 0 1 8 0V10",
        )

    /** Mute microphone: the artboard's microphone. */
    val mic: ImageVector = stroke("mic", MsgrDimens.callGlyphSize, STROKE, MIC_BODY, MIC_STAND)

    /** Unmute microphone: the microphone with the slash the camera glyph uses. */
    val micOff: ImageVector = stroke("micOff", MsgrDimens.callGlyphSize, STROKE, MIC_BODY, MIC_STAND, SLASH)

    /** Turn camera on: the artboard's camera with its slash (the camera is off). */
    val cameraOff: ImageVector = stroke("cameraOff", MsgrDimens.callGlyphSize, STROKE, CAMERA_BODY, CAMERA_LENS, SLASH)

    /** Turn camera off: the camera without the slash. */
    val cameraOn: ImageVector = stroke("cameraOn", MsgrDimens.callGlyphSize, STROKE, CAMERA_BODY, CAMERA_LENS)

    private const val UNITS = 24f
    private const val STROKE = 1.8f
    private const val LOCK_STROKE = 2.2f
    private const val MIC_BODY = "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-3 3a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3z"
    private const val MIC_STAND = "M5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21"
    private const val CAMERA_BODY = "M6 6h6a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3z"
    private const val CAMERA_LENS = "M15 10l6-3v10l-6-3"
    private const val SLASH = "M3 3l18 18"

    private fun stroke(
        name: String,
        size: Dp,
        width: Float,
        vararg paths: String,
    ): ImageVector = ImageVector
        .Builder(name, size, size, UNITS, UNITS)
        .apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
