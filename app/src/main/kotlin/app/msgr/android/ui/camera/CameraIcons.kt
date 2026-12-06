package app.msgr.android.ui.camera

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.IconMask

/**
 * The camera's glyphs, transcribed from Camera.dc.html's SVGs (24-unit viewport). Drawn in black and tinted by the
 * Icon's colour, like ChatListIcons; material-icons-extended is deliberately not a dependency.
 */
internal object CameraIcons {
    /** Close: `M6 6l12 12M18 6L6 18`, stroke 2. */
    val close: ImageVector = stroke("camera-close", CameraDimens.closeGlyph, 2f, "M6 6l12 12M18 6L6 18")

    /** Flash bolt: `M13 3L5 14h6l-1 7 8-11h-6l1-7z`, stroke 2. */
    val flash: ImageVector = stroke("camera-flash", CameraDimens.topGlyph, 2f, "M13 3L5 14h6l-1 7 8-11h-6l1-7z")

    /** Grid: a rounded square split in thirds. */
    val grid: ImageVector =
        stroke(
            "camera-grid",
            CameraDimens.topGlyph,
            2f,
            "M7 4h10a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3z",
            "M9.3 4v16M14.7 4v16M4 9.3h16M4 14.7h16",
        )

    /** The status line's lock, stroke 2.2. */
    val lock: ImageVector =
        stroke(
            "camera-lock",
            CameraDimens.statusGlyph,
            2.2f,
            "M7.5 10h9a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1-2.5 2.5h-9A2.5 2.5 0 0 1 5 17.5v-5A2.5 2.5 0 0 1 7.5 10z",
            "M8 10V7.5a4 4 0 0 1 8 0V10",
        )

    /** Flip camera: two arcs with their arrow heads. */
    val flip: ImageVector =
        stroke(
            "camera-flip",
            CameraDimens.flipGlyph,
            2f,
            "M4 9a8 8 0 0 1 14-3l2 2M20 15a8 8 0 0 1-14 3l-2-2",
            "M20 4v4h-4M4 20v-4h4",
        )

    /** Review: back to the camera. */
    val back: ImageVector = stroke("camera-back", CameraDimens.closeGlyph, 2f, "M15 5l-7 7 7 7")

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
