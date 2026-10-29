package app.msgr.android.ui.group

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The Group info screen's glyphs, transcribed from the Group artboard's SVGs (24-unit viewport, 1.8 stroke) in the
 * same style as ConversationIcons: drawn black and tinted by the Icon.
 */
internal object GroupIcons {
    /** Header: back chevron. */
    val back: ImageVector = stroke("back", "M15 5l-7 7 7 7")

    /** Chip: Call (the artboard's camera with a lens wedge). */
    val call: ImageVector =
        stroke(
            "call",
            "M6 6h6a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3z",
            "M15 10l6-3v10l-6-3",
        )

    /** Chip: Mentions (the bell). */
    val mentions: ImageVector = stroke("mentions", "M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15L6 16zM10 20a2 2 0 0 0 4 0")

    /** Chip: Search (magnifier). */
    val search: ImageVector = stroke("search", "M4.5 11a6.5 6.5 0 1 1 13 0a6.5 6.5 0 1 1-13 0z", "M16 16l4.5 4.5")

    /** Chip: Poll (four bars). */
    val poll: ImageVector = stroke("poll", "M4 18V6M9 18V10M14 18V4M19 18v-6")

    /** Card row: Invite link (two links). */
    val link: ImageVector =
        stroke(
            "link",
            "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1",
        )

    /** Card row: Disappearing messages (the stopwatch). */
    val timer: ImageVector =
        stroke(
            "timer",
            "M4.5 13a7.5 7.5 0 1 1 15 0a7.5 7.5 0 1 1-15 0z",
            "M12 9v4l2.5 2M9.5 2.5h5",
        )

    /** Members header (MSGR-6.4-ANDROID): "Add members", a person with a plus. */
    val addPerson: ImageVector =
        stroke("add_person", "M5.5 8a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0z", "M3 20a6 6 0 0 1 12 0M18 8v6M15 11h6")

    /** Add members (MSGR-6.4-ANDROID): a selected chip's remove cross, and a checked row's tick. */
    val remove: ImageVector = stroke("remove", "M6 6l12 12M18 6L6 18")
    val check: ImageVector = stroke("check", "M5 12.5l4.5 4.5L19 7.5")

    private const val UNITS = 24f
    private const val STROKE = 1.8f

    private fun stroke(
        name: String,
        vararg paths: String,
    ): ImageVector = ImageVector
        .Builder(name, MsgrDimens.groupGlyphSize, MsgrDimens.groupGlyphSize, UNITS, UNITS)
        .apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = STROKE,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
