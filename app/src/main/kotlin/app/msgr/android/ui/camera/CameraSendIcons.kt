package app.msgr.android.ui.camera

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.IconMask

/** The review and send glyphs, transcribed from CameraSend.dc.html's SVGs (24-unit viewport), tinted by the Icon. */
internal object CameraSendIcons {
    /** Retake: `M15 6l-6 6 6 6`, stroke 2, 22px. */
    val retake: ImageVector = stroke("send-retake", CameraSendDimens.retakeGlyph, 2f, "M15 6l-6 6 6 6")

    /** The search field's magnifier: a circle (cx 11, cy 11, r 6.5) and `M16 16l4.5 4.5`, stroke 2, 16px. */
    val search: ImageVector =
        stroke(
            "send-search",
            CameraSendDimens.searchIcon,
            2f,
            "M11 4.5a6.5 6.5 0 1 1 0 13a6.5 6.5 0 1 1 0-13z",
            "M16 16l4.5 4.5",
        )

    /** The checked box's tick: `M5 12.5l4.5 4.5L19 7.5`, stroke 3.4, 12px. */
    val tick: ImageVector =
        stroke("send-tick", CameraSendDimens.checkTick, CameraSendDimens.TICK_STROKE_OF_24, "M5 12.5l4.5 4.5L19 7.5")

    /** Send's arrow: `M5 12h14M13 6l6 6-6 6`, stroke 2.2, 18px. */
    val arrow: ImageVector =
        stroke("send-arrow", CameraSendDimens.sendArrow, CameraSendDimens.ARROW_STROKE_OF_24, "M5 12h14M13 6l6 6-6 6")

    /** Rotate (MSGR-31.22-ANDROID, not drawn on the artboard): a clockwise arc with an arrowhead, stroke 2, 22px. */
    val rotate: ImageVector =
        stroke("edit-rotate", CameraSendDimens.retakeGlyph, 2f, "M20 12a8 8 0 1 1-2.3-5.7", "M20 4v5h-5")

    /** Undo stroke (MSGR-31.22-ANDROID, not drawn on the artboard): a turn-back arrow, stroke 2, 22px. */
    val undo: ImageVector =
        stroke("edit-undo", CameraSendDimens.retakeGlyph, 2f, "M9 14L4 9l5-5", "M4 9h10a6 6 0 0 1 0 12h-3")

    private const val UNITS = 24f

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
                    stroke = IconMask,
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
