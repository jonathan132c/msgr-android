package app.msgr.android.ui.stories

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.IconMask
import app.msgr.android.ui.theme.StoryComposeDimens

/**
 * The New story artboard's glyphs (MSGR-23.8-ANDROID), transcribed from its SVGs (24-unit viewport): Cancel's cross
 * (22, stroke 2), Add link's chain (18, stroke 2) and Post's arrow (18, stroke 2.2). Drawn black, tinted by the caller.
 */
internal object StoryComposeIcons {
    val close: ImageVector = icon("close", StoryComposeDimens.cancelGlyph, CLOSE_STROKE, "M6 6l12 12M18 6L6 18")

    val link: ImageVector =
        icon(
            "link",
            StoryComposeDimens.canvasButtonGlyph,
            CLOSE_STROKE,
            "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1",
        )

    val arrow: ImageVector =
        icon("arrow", StoryComposeDimens.postGlyph, ARROW_STROKE, "M5 12h14M13 6l6 6-6 6")

    private const val ICON_UNITS = 24f
    private const val CLOSE_STROKE = 2f
    private const val ARROW_STROKE = 2.2f

    private fun icon(
        name: String,
        size: Dp,
        stroke: Float,
        vararg paths: String,
    ): ImageVector = ImageVector
        .Builder(name, size, size, ICON_UNITS, ICON_UNITS)
        .apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    stroke = IconMask,
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
