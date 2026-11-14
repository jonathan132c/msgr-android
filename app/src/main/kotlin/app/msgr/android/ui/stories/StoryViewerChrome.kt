package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.STORY_VIEWER_SUBTITLE_ALPHA
import app.msgr.android.ui.theme.storyViewerAvatarInk
import app.msgr.android.ui.theme.storyViewerAvatarRadius
import app.msgr.android.ui.theme.storyViewerAvatarSize
import app.msgr.android.ui.theme.storyViewerAvatarTint
import app.msgr.android.ui.theme.storyViewerBarGap
import app.msgr.android.ui.theme.storyViewerBarHeight
import app.msgr.android.ui.theme.storyViewerBarMargin
import app.msgr.android.ui.theme.storyViewerBarRadius
import app.msgr.android.ui.theme.storyViewerBarTop
import app.msgr.android.ui.theme.storyViewerBarUpcoming
import app.msgr.android.ui.theme.storyViewerBarWatched
import app.msgr.android.ui.theme.storyViewerButtonSize
import app.msgr.android.ui.theme.storyViewerHeaderEnd
import app.msgr.android.ui.theme.storyViewerHeaderGap
import app.msgr.android.ui.theme.storyViewerHeaderHeight
import app.msgr.android.ui.theme.storyViewerHeaderStart
import app.msgr.android.ui.theme.storyViewerHeaderTop
import app.msgr.android.ui.theme.storyViewerInitials
import app.msgr.android.ui.theme.storyViewerInk
import app.msgr.android.ui.theme.storyViewerName
import app.msgr.android.ui.theme.storyViewerSubtitle

// The story viewer's chrome above the stage (MSGR-23.11-ANDROID): the progress bars and the header, per the Story
// viewer artboard (values in ui/theme/StoryViewerDimens.kt).

/** One 3 dp bar per story: watched 95 % white, upcoming 30 %, the current one filled [fill] of its width. */
@Composable
internal fun ProgressBars(
    index: Int,
    count: Int,
    fill: Float,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.storyViewerBarMargin,
                end = MsgrDimens.storyViewerBarMargin,
                top = MsgrDimens.storyViewerBarTop,
            ).semantics { hideFromAccessibility() },
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storyViewerBarGap),
    ) {
        repeat(count) { bar ->
            val watched = bar < index - 1
            Box(
                modifier =
                Modifier
                    .weight(1f)
                    .height(MsgrDimens.storyViewerBarHeight)
                    .clip(RoundedCornerShape(MsgrDimens.storyViewerBarRadius))
                    .background(if (watched) MsgrColors.storyViewerBarWatched else MsgrColors.storyViewerBarUpcoming)
                    .semantics { hideFromAccessibility() }
                    .testTag(StoryViewerTags.bar(bar)),
            ) {
                if (bar == index - 1) {
                    Box(
                        modifier =
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fill)
                            .background(MsgrColors.storyViewerInk)
                            .testTag(StoryViewerTags.BAR_FILL),
                    )
                }
            }
        }
    }
}

/** Avatar, name, "<age> · <i> of <n>", then Pause/Play, More options (its menu) and Close, each 44 dp. */
@Composable
internal fun StoryHeader(
    ui: StoryViewerUi,
    actions: StoryViewerActions,
    menuOpen: Boolean,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.storyViewerHeaderStart,
                end = MsgrDimens.storyViewerHeaderEnd,
                top = MsgrDimens.storyViewerHeaderTop,
            ).height(MsgrDimens.storyViewerHeaderHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storyViewerHeaderGap),
    ) {
        HeaderTitle(ui)
        HeaderButton(
            icon = if (ui.paused) StoryViewerIcons.play else StoryViewerIcons.pause,
            label = stringResource(if (ui.paused) R.string.story_viewer_play else R.string.story_viewer_pause),
            tag = StoryViewerTags.PAUSE,
            onClick = actions.onTogglePause,
        )
        Box {
            HeaderButton(
                icon = StoryViewerIcons.more,
                label = stringResource(R.string.story_viewer_more),
                tag = StoryViewerTags.MORE,
                onClick = { actions.onMenu(true) },
            )
            StoryViewerMenu(expanded = menuOpen, onDismiss = { actions.onMenu(false) }, onGoToChat = actions.onGoToChat)
        }
        HeaderButton(
            icon = StoryViewerIcons.close,
            label = stringResource(R.string.story_viewer_close),
            tag = StoryViewerTags.CLOSE,
            onClick = actions.onClose,
        )
    }
}

/** The 36 dp avatar (decorative) and the name over "<age> · <i> of <n>". */
@Composable
private fun RowScope.HeaderTitle(ui: StoryViewerUi) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.storyViewerAvatarSize)
            .clip(RoundedCornerShape(MsgrDimens.storyViewerAvatarRadius))
            .background(MsgrColors.storyViewerAvatarTint)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(ui.initials, style = MsgrTypography.storyViewerInitials, color = MsgrColors.storyViewerAvatarInk)
    }
    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = ui.title,
            style = MsgrTypography.storyViewerName,
            color = MsgrColors.storyViewerInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(StoryViewerTags.NAME),
        )
        Text(
            text = stringResource(R.string.story_viewer_subtitle, ui.age, ui.index, ui.count),
            style = MsgrTypography.storyViewerSubtitle,
            color = MsgrColors.storyViewerInk,
            maxLines = 1,
            modifier = Modifier.alpha(STORY_VIEWER_SUBTITLE_ALPHA).testTag(StoryViewerTags.SUBTITLE),
        )
    }
}

@Composable
private fun HeaderButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.storyViewerButtonSize)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MsgrColors.storyViewerInk)
    }
}
