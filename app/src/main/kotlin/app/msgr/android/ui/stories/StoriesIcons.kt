package app.msgr.android.ui.stories

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.storiesBadgeGlyph
import app.msgr.android.ui.theme.storiesButtonGlyph
import app.msgr.android.ui.theme.storiesLockSize

/**
 * The Stories artboard's glyphs (MSGR-23.2-ANDROID), transcribed from its SVGs (24-unit viewport): the text-story "T"
 * and the camera at stroke 1.8, the badge's plus at 3, the footer's lock at 2. Drawn black and tinted by the caller.
 */
internal object StoriesIcons {
    val textStory: ImageVector =
        icon("text_story", MsgrDimens.storiesButtonGlyph, BUTTON_STROKE, StrokeCap.Round, "M5 6h14M12 6v13M9 19h6")

    val photoStory: ImageVector =
        icon(
            "photo_story",
            MsgrDimens.storiesButtonGlyph,
            BUTTON_STROKE,
            StrokeCap.Round,
            "M6 7h12a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3z",
            "M9 7l1.5-3h3L15 7",
            "M8.5 13.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0z",
        )

    val plus: ImageVector = icon("plus", MsgrDimens.storiesBadgeGlyph, PLUS_STROKE, StrokeCap.Round, "M12 5v14M5 12h14")

    val lock: ImageVector =
        icon(
            "lock",
            MsgrDimens.storiesLockSize,
            LOCK_STROKE,
            StrokeCap.Butt,
            "M7.5 10h9a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1-2.5 2.5h-9A2.5 2.5 0 0 1 5 17.5v-5A2.5 2.5 0 0 1 7.5 10z",
            "M8 10V7.5a4 4 0 0 1 8 0V10",
        )

    private const val ICON_UNITS = 24f
    private const val BUTTON_STROKE = 1.8f
    private const val PLUS_STROKE = 3f
    private const val LOCK_STROKE = 2f

    private fun icon(
        name: String,
        size: Dp,
        stroke: Float,
        cap: StrokeCap,
        vararg paths: String,
    ): ImageVector = ImageVector
        .Builder(name, size, size, ICON_UNITS, ICON_UNITS)
        .apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = stroke,
                    strokeLineCap = cap,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
