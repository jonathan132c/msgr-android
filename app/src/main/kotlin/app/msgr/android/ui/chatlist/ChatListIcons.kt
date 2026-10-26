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

    /** The dashed "Edit folders" chip's pencil (MSGR-3.14-ANDROID; the Folders artboard's edit glyph). */
    val editFolders: ImageVector = stroke("edit-folders", MsgrDimens.newFolderGlyphSize, STROKE, PENCIL)

    // Chat folders screen (MSGR-3.14-ANDROID, Folders artboard).

    /** "Back to chats". */
    val back: ImageVector = stroke("back", MsgrDimens.backGlyphSize, STROKE, "M15 5l-7 7 7 7")

    /** A folder row's "Edit <name>" pencil. */
    val edit: ImageVector = stroke("edit", MsgrDimens.folderGlyphSize, STROKE, PENCIL)

    /** A folder row's "Delete <name>" bin. */
    val trash: ImageVector =
        stroke("trash", MsgrDimens.folderGlyphSize, STROKE, "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3")

    /** The reorder handle's three dot rows (y centres in the 24-unit viewport); declared before [reorder] reads it. */
    private val REORDER_ROWS = listOf(6f, 12f, 18f)

    /** A folder row's reorder handle: six filled dots. */
    val reorder: ImageVector =
        ImageVector
            .Builder("reorder", MsgrDimens.folderGlyphSize, MsgrDimens.folderGlyphSize, UNITS, UNITS)
            .apply {
                val dots =
                    REORDER_ROWS.flatMap { y ->
                        listOf(circle(cx = 9f, cy = y, r = DOT_R), circle(cx = 15f, cy = y, r = DOT_R))
                    }
                dots.forEach { dot -> addPath(pathData = addPathNodes(dot), fill = SolidColor(Color.Black)) }
            }.build()

    /** "Create folder"'s plus (2-unit stroke). */
    val plus: ImageVector = stroke("plus", MsgrDimens.folderGlyphSize, FAB_STROKE, "M12 5v14M5 12h14")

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
    val pen: ImageVector = stroke("pen", MsgrDimens.fabGlyphSize, FAB_STROKE, PENCIL)

    private const val PENCIL = "M4 20l1-4L16 5l3 3L8 19l-4 1z"
    private const val UNITS = 24f
    private const val STROKE = 1.8f
    private const val FAB_STROKE = 2f
    private const val DOT_RADIUS = 1.8f
    private const val DOT_R = 1.6f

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
