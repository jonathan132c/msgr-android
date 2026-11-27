package app.msgr.android.ui.conversation

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.IconMask
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The conversation screen's glyphs, transcribed from the Conversation artboard's SVGs (24-unit viewport) in the
 * same style as ChatListIcons: drawn black and tinted by the Icon. The send arrow is the one glyph the artboard does
 * not draw (it shows only the mic); it follows the same stroke style.
 */
internal object ConversationIcons {
    /** Header: back chevron. */
    val back: ImageVector = stroke("back", MsgrDimens.conversationGlyphSize, STROKE, "M15 5l-7 7 7 7")

    /** Header: video camera. */
    val video: ImageVector =
        stroke(
            "video",
            MsgrDimens.conversationGlyphSize,
            STROKE,
            "M6 6h6a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V9a3 3 0 0 1 3-3z",
            "M15 10l6-3v10l-6-3",
        )

    /** Header: phone handset. */
    val phone: ImageVector =
        stroke(
            "phone",
            MsgrDimens.conversationGlyphSize,
            STROKE,
            "M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a1 1 0 0 1-1 1A15 15 0 0 1 4 5a1 1 0 0 1 1-1z",
        )

    /** Header: the verified tick after the name (2.2-unit stroke). */
    val verified: ImageVector = stroke("verified", MsgrDimens.verifiedSize, VERIFIED_STROKE, "M5 12.5l4.5 4.5L19 7.5")

    /** The disappearing-message stopwatch (header subtitle and timer rows). */
    val timer: ImageVector =
        stroke(
            "timer",
            MsgrDimens.timerGlyphSize,
            TIMER_STROKE,
            circle(cx = 12f, cy = 13f, r = 7.5f),
            "M12 9v4l2.5 2M9.5 2.5h5",
        )

    /** Pinned banner: the pin. */
    val pin: ImageVector = stroke("pin", MsgrDimens.pinGlyphSize, STROKE, "M9 4h6l-1 6 3 3H7l3-3-1-6zM12 13v7")

    /** Voice note: the filled play triangle. */
    val play: ImageVector =
        ImageVector
            .Builder("play", MsgrDimens.playGlyphSize, MsgrDimens.playGlyphSize, UNITS, UNITS)
            .apply { addPath(pathData = addPathNodes("M8 5l11 7-11 7V5z"), fill = IconMask) }
            .build()

    /** Voice note playing: the filled pause bars (MSGR-5.4-ANDROID). */
    val pause: ImageVector =
        ImageVector
            .Builder("pause", MsgrDimens.playGlyphSize, MsgrDimens.playGlyphSize, UNITS, UNITS)
            .apply { addPath(pathData = addPathNodes(PAUSE_BARS), fill = IconMask) }
            .build()

    /** A file attachment: a page with a folded corner (MSGR-5.4-ANDROID). */
    val file: ImageVector =
        stroke("file", MsgrDimens.conversationGlyphSize, STROKE, "M7 3h7l5 5v13H7z", "M14 3v5h5")

    /** View-once: the circled 1. */
    val viewOnce: ImageVector =
        stroke("viewOnce", MsgrDimens.viewOnceGlyphSize, STROKE, circle(cx = 12f, cy = 12f, r = 8.5f), "M11 9l1.5-1v8")

    /** Composer: add attachment. */
    val plus: ImageVector = stroke("plus", MsgrDimens.conversationGlyphSize, STROKE, "M12 5v14M5 12h14")

    /** Composer: record voice message. */
    val mic: ImageVector =
        stroke(
            "mic",
            MsgrDimens.conversationGlyphSize,
            STROKE,
            "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-3 3a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3z",
            "M5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21",
        )

    /** Composer: send (not on the artboard; replaces the mic while the field has text). */
    val send: ImageVector = stroke("send", MsgrDimens.conversationGlyphSize, SEND_STROKE, "M5 12h14M13 6l6 6-6 6")

    /** Safety numbers (MSGR-2.6-ANDROID): the shield on the change notice and the accept gate. */
    val safetyNumber: ImageVector =
        stroke(
            "safetyNumber",
            MsgrDimens.timerGlyphSize,
            STROKE,
            "M12 3l7 3v5c0 4.5-3 8.5-7 10c-4-1.5-7-5.5-7-10V6l7-3z",
            "M9 12l2 2 4-4",
        )

    /** Safety numbers (MSGR-2.6-ANDROID): the same shield with a cross, for a scan that does not match. */
    val safetyNumberMismatch: ImageVector =
        stroke(
            "safetyNumberMismatch",
            MsgrDimens.timerGlyphSize,
            STROKE,
            "M12 3l7 3v5c0 4.5-3 8.5-7 10c-4-1.5-7-5.5-7-10V6l7-3z",
            "M9.5 9.5l5 5M14.5 9.5l-5 5",
        )

    /** Header: the three-dot overflow menu (MSGR-29.1-ANDROID), round-capped dots in the header's stroke style. */
    val more: ImageVector =
        stroke("more", MsgrDimens.conversationGlyphSize, MORE_STROKE, "M12 5h.01M12 12h.01M12 19h.01")

    /** Reply chip: cancel. */
    val close: ImageVector = stroke("close", MsgrDimens.pinGlyphSize, STROKE, "M6 6l12 12M18 6L6 18")

    private const val UNITS = 24f
    private const val PAUSE_BARS = "M7 5h3.5v14H7zM13.5 5H17v14h-3.5z"
    private const val STROKE = 1.8f
    private const val VERIFIED_STROKE = 2.2f
    private const val TIMER_STROKE = 2f
    private const val SEND_STROKE = 2f
    private const val MORE_STROKE = 2.6f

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
