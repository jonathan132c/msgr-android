package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.storiesActiveRing
import app.msgr.android.ui.theme.storiesAvatarSize
import app.msgr.android.ui.theme.storiesDash
import app.msgr.android.ui.theme.storiesDashGap
import app.msgr.android.ui.theme.storiesLineStrong
import app.msgr.android.ui.theme.storiesMyRing
import app.msgr.android.ui.theme.storiesName
import app.msgr.android.ui.theme.storiesNewRing
import app.msgr.android.ui.theme.storiesRingRadius
import app.msgr.android.ui.theme.storiesTileInset
import app.msgr.android.ui.theme.storiesTileRadius
import app.msgr.android.ui.theme.storiesViewedRing

/**
 * A 56 dp Stories avatar (MSGR-23.2-ANDROID, the Stories artboard): the decorative ring at radius 20 dp — My story's
 * 2 dp dashed line-strong ([mine]), a New row's 2.5 dp accent ([fresh]), a Viewed row's 2 dp line-strong — and the
 * initials tile inset 5 dp at radius 15 dp. No semantics: the row's label already names the person.
 */
// detekt LongParameterList: the tile's initials and colours, the ring's two states and the screenshot flag.
@Suppress("LongParameterList")
@Composable
internal fun StoryAvatar(
    initials: String,
    tint: Color,
    ink: Color,
    fresh: Boolean,
    mine: Boolean = false,
    screenshotsAllowed: Boolean = false,
) {
    val color = if (fresh && !mine) MsgrColors.accent else MsgrColors.storiesLineStrong
    val width =
        when {
            mine -> MsgrDimens.storiesMyRing
            fresh -> MsgrDimens.storiesNewRing
            else -> MsgrDimens.storiesViewedRing
        }
    // MSGR-33.6-ANDROID: the shared PersonAvatar adds the warning dot beside the ring tile, outside the cleared
    // semantics (the row's label names the person; the dot is its own node).
    PersonAvatar(size = MsgrDimens.storiesAvatarSize, screenshotsAllowed = screenshotsAllowed) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .ringBehind(color, width, dashed = mine)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                Modifier
                    .padding(MsgrDimens.storiesTileInset)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(MsgrDimens.storiesTileRadius))
                    .background(tint),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = initials, style = MsgrTypography.storiesName, color = ink)
            }
        }
    }
}

/**
 * The solid circular [color] ring of an active own story (MSGR-23.18-ANDROID): a [storiesActiveRing] stroke drawn
 * inside the bounds at radius size/2 - stroke/2, behind the content.
 */
internal fun Modifier.activeStoryRing(color: Color): Modifier = drawBehind {
    val stroke = MsgrDimens.storiesActiveRing.toPx()
    drawCircle(color = color, radius = (size.minDimension - stroke) / 2, style = Stroke(width = stroke))
}

/** The ring as a rounded-rect stroke drawn inside the avatar's bounds (CSS border at inset 0). */
private fun Modifier.ringBehind(
    color: Color,
    width: Dp,
    dashed: Boolean,
): Modifier = drawBehind {
    val stroke = width.toPx()
    val half = stroke / 2
    val intervals = floatArrayOf(MsgrDimens.storiesDash.toPx(), MsgrDimens.storiesDashGap.toPx())
    val dashes = PathEffect.dashPathEffect(intervals)
    drawRoundRect(
        color = color,
        topLeft = Offset(half, half),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(MsgrDimens.storiesRingRadius.toPx() - half),
        style = Stroke(width = stroke, pathEffect = if (dashed) dashes else null),
    )
}
