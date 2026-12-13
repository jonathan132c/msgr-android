package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import app.msgr.android.ui.theme.PersonAvatarFrame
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
 * initials tile inset 5 dp at radius 15 dp. No semantics on the ring and tile: the row's label already names the
 * person. [personAci] (MSGR-33.6-ANDROID) is the person whose avatar this is — null for My story and a group's
 * story — and the shared frame draws their screenshot warning dot as a SIBLING of the semantics-cleared ring, so it
 * keeps its node.
 */
// LongParameterList: the avatar's colours and ring state, plus the frame's person and dot tag (MSGR-33.6-ANDROID).
@Suppress("LongParameterList")
@Composable
internal fun StoryAvatar(
    initials: String,
    tint: Color,
    ink: Color,
    fresh: Boolean,
    mine: Boolean = false,
    personAci: String? = null,
    dotTag: String = "",
) {
    val color = if (fresh && !mine) MsgrColors.accent else MsgrColors.storiesLineStrong
    val width =
        when {
            mine -> MsgrDimens.storiesMyRing
            fresh -> MsgrDimens.storiesNewRing
            else -> MsgrDimens.storiesViewedRing
        }
    PersonAvatarFrame(personAci, MsgrDimens.storiesAvatarSize, dotTag) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.storiesAvatarSize)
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
