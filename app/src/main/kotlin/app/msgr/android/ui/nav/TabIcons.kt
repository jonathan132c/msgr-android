package app.msgr.android.ui.nav

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import app.msgr.android.ui.theme.MsgrDimens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The four tab icons, transcribed from the Main artboard's SVGs (24-unit viewport, 1.8 stroke). Drawn in
 * black and tinted by the tab's selected/unselected color.
 */
internal object TabIcons {
    val chats: ImageVector =
        strokeIcon(
            "chats",
            "M4 6a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3h-6l-5 4v-4a3 3 0 0 1-2-3V6z",
            cap = StrokeCap.Butt,
        )

    val calls: ImageVector =
        strokeIcon(
            "calls",
            "M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a1 1 0 0 1-1 1A15 15 0 0 1 4 5a1 1 0 0 1 1-1z",
            cap = StrokeCap.Butt,
        )

    // A dashed ring (r 8.5, dash 4 / gap 3) around a solid r 3.5 circle. Vector paths have no dash support,
    // so the dashes are drawn as separate arcs.
    val stories: ImageVector =
        ImageVector
            .Builder("stories", MsgrDimens.tabIconSize, MsgrDimens.tabIconSize, ICON_UNITS, ICON_UNITS)
            .apply {
                strokePath(dashedRing(STORY_RING_RADIUS, STORY_DASH, STORY_GAP), StrokeCap.Butt)
                strokePath(circle(STORY_DOT_RADIUS), StrokeCap.Butt)
            }.build()

    val settings: ImageVector =
        ImageVector
            .Builder("settings", MsgrDimens.tabIconSize, MsgrDimens.tabIconSize, ICON_UNITS, ICON_UNITS)
            .apply {
                strokePath(addPathNodes("M4 7h10M18 7h2M4 17h2M10 17h10"), StrokeCap.Round)
                strokePath(circle(SETTINGS_KNOB_RADIUS, cx = 16f, cy = 7f), StrokeCap.Round)
                strokePath(circle(SETTINGS_KNOB_RADIUS, cx = 8f, cy = 17f), StrokeCap.Round)
            }.build()

    private const val ICON_UNITS = 24f
    private const val CENTER = 12f
    private const val STROKE = 1.8f
    private const val STORY_RING_RADIUS = 8.5f
    private const val STORY_DOT_RADIUS = 3.5f
    private const val STORY_DASH = 4f
    private const val STORY_GAP = 3f
    private const val SETTINGS_KNOB_RADIUS = 2f

    private fun strokeIcon(
        name: String,
        pathData: String,
        cap: StrokeCap,
    ): ImageVector = ImageVector
        .Builder(name, MsgrDimens.tabIconSize, MsgrDimens.tabIconSize, ICON_UNITS, ICON_UNITS)
        .apply { strokePath(addPathNodes(pathData), cap) }
        .build()

    private fun ImageVector.Builder.strokePath(
        nodes: List<PathNode>,
        cap: StrokeCap,
    ) {
        addPath(
            pathData = nodes,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = STROKE,
            strokeLineCap = cap,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    private fun circle(
        radius: Float,
        cx: Float = CENTER,
        cy: Float = CENTER,
    ): List<PathNode> = PathBuilder()
        .apply {
            val diameter = 2 * radius
            moveTo(cx - radius, cy)
            arcToRelative(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, diameter, 0f)
            arcToRelative(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, -diameter, 0f)
            close()
        }.nodes

    private fun dashedRing(
        radius: Float,
        dash: Float,
        gap: Float,
    ): List<PathNode> {
        val circumference = 2 * PI * radius
        val dashCount = (circumference / (dash + gap)).toInt()
        val period = 2 * PI / dashCount
        val dashSweep = period * dash / (dash + gap)
        return PathBuilder()
            .apply {
                repeat(dashCount) { i ->
                    val start = i * period
                    val end = start + dashSweep
                    moveTo(CENTER + radius * cos(start).toFloat(), CENTER + radius * sin(start).toFloat())
                    arcTo(
                        radius,
                        radius,
                        0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        CENTER + radius * cos(end).toFloat(),
                        CENTER + radius * sin(end).toFloat(),
                    )
                }
            }.nodes
    }
}
