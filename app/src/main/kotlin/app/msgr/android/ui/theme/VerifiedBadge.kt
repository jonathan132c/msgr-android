package app.msgr.android.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified

/**
 * The ONE verified badge (MSGR-30.2-ANDROID): the Main artboard's ten-lobe seal filled with the accent fade (accent1
 * at the top-start, accent2 at the bottom-end — [accentFillBrush], static, so it never grows on a press), ringed in
 * the background colour so it separates from whatever it overlaps, with an on-accent checkmark. Drawn rather than an
 * Icon because a brush fill and a ring painted under it are not a tint. The ring overhangs [size] by 0.7 of the
 * artboard's 24 units, as the artboard's `overflow: visible` does; nothing clips it.
 *
 * Shown for a one-to-one contact whose safety number is marked verified: on the chat-list avatar, the Add members
 * tiles, and after the name in the conversation header and the contact profile. [contentDescription] null is
 * decorative (the chat-list avatar carries "verified" in its own description instead).
 */
@Composable
fun VerifiedBadge(
    size: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val brush = accentFillBrush()
    val ring = MsgrColors.background
    val tick = MsgrColors.onAccent
    Spacer(
        modifier
            .then(
                if (contentDescription != null) {
                    Modifier.semantics {
                        this.contentDescription = contentDescription
                        role = Role.Image
                    }
                } else {
                    Modifier
                },
            ).size(size)
            .drawWithCache {
                val scale = this.size.width / VERIFIED_BADGE_UNITS
                val seal = badgePath(VERIFIED_BADGE_SEAL, scale)
                val check = badgePath(VERIFIED_BADGE_TICK, scale)
                val ringStroke = Stroke(width = VERIFIED_BADGE_RING * scale)
                val checkStroke =
                    Stroke(width = VERIFIED_BADGE_CHECK * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    // paint-order: stroke — the ring first, so the fill covers its inner half.
                    drawPath(seal, ring, style = ringStroke)
                    drawPath(seal, brush)
                    drawPath(check, tick, style = checkStroke)
                }
            },
    )
}

/**
 * A badge sized to one line of [style] (the header and profile sites): the style's line height when it sets one,
 * else the height the font's own metrics give a single line — what the name's Text measures, not its font size.
 */
@Composable
fun verifiedBadgeSizeFor(style: TextStyle): Dp {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 1)
    return remember(style, density, measurer) {
        with(density) {
            if (style.lineHeight.isSpecified) {
                style.lineHeight.toDp()
            } else {
                measurer.measure(LINE_PROBE, style, maxLines = 1).size.height.toDp()
            }
        }
    }
}

/** One line of text, measured for its height only; never shown. */
private const val LINE_PROBE = "Ag"

/** An artboard path (24-unit viewBox) scaled by [factor] into the badge's pixels. */
private fun badgePath(
    data: String,
    factor: Float,
): Path = PathParser().parsePathString(data).toPath().apply { transform(Matrix().apply { scale(factor, factor) }) }
