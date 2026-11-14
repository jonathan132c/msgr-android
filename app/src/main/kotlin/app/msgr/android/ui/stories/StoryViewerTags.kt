package app.msgr.android.ui.stories

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.storyViewerCloseGlyph
import app.msgr.android.ui.theme.storyViewerGlyph

/** Test tags of the story viewer (MSGR-23.11-ANDROID). */
object StoryViewerTags {
    const val ROOT = "story-viewer"
    const val STAGE = "story-viewer.stage"
    const val TEXT = "story-viewer.text"
    const val CAPTION = "story-viewer.caption"
    const val PHOTO = "story-viewer.photo"
    const val VIDEO = "story-viewer.video"
    const val FAILED = "story-viewer.failed"
    const val NAME = "story-viewer.name"
    const val SUBTITLE = "story-viewer.subtitle"
    const val PAUSE = "story-viewer.pause"
    const val MORE = "story-viewer.more"
    const val GO_TO_CHAT = "story-viewer.go-to-chat"
    const val CLOSE = "story-viewer.close"
    const val LINK = "story-viewer.link"

    /** The filled part of the current bar (its measured width over the track's is the fill). */
    const val BAR_FILL = "story-viewer.bar-fill"

    /** Progress bar [index] (0-based); hidden from accessibility. */
    fun bar(index: Int): String = "story-viewer.bar.$index"
}

/**
 * The Story viewer artboard's glyphs, transcribed from its SVGs (24-unit viewport): Pause (two filled bars), More
 * options (three filled dots) and Close (an X at stroke 2.2). Drawn black and tinted by the caller. Play is the
 * conventional filled triangle (the artboard draws only the playing state).
 */
internal object StoryViewerIcons {
    val pause: ImageVector =
        filled(
            "pause",
            MsgrDimens.storyViewerGlyph,
            "M7 5h2a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z",
            "M15 5h2a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z",
        )

    val play: ImageVector =
        filled(
            "play",
            MsgrDimens.storyViewerGlyph,
            "M8 5.5v13a1 1 0 0 0 1.5 0.86l10.4-6.5a1 1 0 0 0 0-1.72L9.5 4.64A1 1 0 0 0 8 5.5z",
        )

    val more: ImageVector =
        filled(
            "more",
            MsgrDimens.storyViewerGlyph,
            "M3.2 12a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0-3.6 0z",
            "M10.2 12a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0-3.6 0z",
            "M17.2 12a1.8 1.8 0 1 0 3.6 0a1.8 1.8 0 1 0-3.6 0z",
        )

    val close: ImageVector =
        ImageVector
            .Builder("close", MsgrDimens.storyViewerCloseGlyph, MsgrDimens.storyViewerCloseGlyph, UNITS, UNITS)
            .addPath(
                pathData = addPathNodes("M6 6l12 12M18 6L6 18"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = CLOSE_STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()

    private const val UNITS = 24f
    private const val CLOSE_STROKE = 2.2f

    private fun filled(
        name: String,
        size: Dp,
        vararg paths: String,
    ): ImageVector = ImageVector
        .Builder(name, size, size, UNITS, UNITS)
        .apply { paths.forEach { addPath(pathData = addPathNodes(it), fill = SolidColor(Color.Black)) } }
        .build()
}
