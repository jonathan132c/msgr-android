package app.msgr.android.ui.chatlist

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The chat list's glyphs, transcribed from the Main artboard's SVGs (24-unit viewport). Drawn in black and tinted
 * by the Icon's color, like TabIcons; material-icons-extended is deliberately not a dependency.
 */
internal object ChatListIcons {
    /** Header: camera body, lens housing and lens. */
    val camera: ImageVector =
        stroke(
            "camera",
            MsgrDimens.headerGlyphSize,
            STROKE,
            "M6 7h12a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3z",
            "M9 7l1.5-3h3L15 7",
            circle(cx = 12f, cy = 13.5f, r = 3.5f),
        )

    /** Header: three filled dots. */
    val moreOptions: ImageVector =
        ImageVector
            .Builder("more", MsgrDimens.headerGlyphSize, MsgrDimens.headerGlyphSize, UNITS, UNITS)
            .apply {
                listOf(
                    circle(cx = 5f, cy = 12f, r = DOT_RADIUS),
                    circle(cx = 12f, cy = 12f, r = DOT_RADIUS),
                    circle(cx = 19f, cy = 12f, r = DOT_RADIUS),
                ).forEach { dot -> addPath(pathData = addPathNodes(dot), fill = SolidColor(Color.Black)) }
            }.build()

    /** Search field magnifier. */
    val search: ImageVector =
        stroke("search", MsgrDimens.searchIconSize, STROKE, circle(cx = 11f, cy = 11f, r = 6.5f), "M16 16l4.5 4.5")

    /** The dashed "New folder" chip's plus. */
    val plus: ImageVector = stroke("plus", MsgrDimens.newFolderGlyphSize, STROKE, "M12 5v14M5 12h14")

    /** Message-request banner: a person. */
    val person: ImageVector =
        stroke(
            "person",
            MsgrDimens.requestIconSize,
            STROKE,
            circle(cx = 12f, cy = 8f, r = 3.5f),
            "M5 20a7 7 0 0 1 14 0",
        )

    /** Message-request banner: the trailing chevron. */
    val chevron: ImageVector = stroke("chevron", MsgrDimens.chevronSize, STROKE, "M9 5l7 7-7 7")

    /** The self conversation's avatar: a note page. */
    val note: ImageVector =
        stroke("note", MsgrDimens.avatarGlyphSize, STROKE, "M6 3h9l4 4v14H6V3z", "M9 11h7M9 15h5")

    /** The "New message" FAB: a pen (2-unit stroke). */
    val pen: ImageVector = stroke("pen", MsgrDimens.fabGlyphSize, FAB_STROKE, "M4 20l1-4L16 5l3 3L8 19l-4 1z")

    private const val UNITS = 24f
    private const val STROKE = 1.8f
    private const val FAB_STROKE = 2f
    private const val DOT_RADIUS = 1.8f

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

    /** An SVG <circle> as path data: two half-circle arcs. */
    private fun circle(
        cx: Float,
        cy: Float,
        r: Float,
    ): String {
        val d = r + r
        return "M${cx - r} ${cy}a$r $r 0 1 1 $d 0a$r $r 0 1 1 ${-d} 0z"
    }
}
