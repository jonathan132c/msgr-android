package app.msgr.android.ui.stories

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.android.ui.theme.storiesActivePreviewInset
import app.msgr.android.ui.theme.storiesAvatarSize
import app.msgr.android.ui.theme.storiesBadgeBorder
import app.msgr.android.ui.theme.storiesBadgeOffset
import app.msgr.android.ui.theme.storiesBadgeRadius
import app.msgr.android.ui.theme.storiesBadgeSize
import app.msgr.android.ui.theme.storiesCardMarginBottom
import app.msgr.android.ui.theme.storiesCardMarginHorizontal
import app.msgr.android.ui.theme.storiesCardMarginTop
import app.msgr.android.ui.theme.storiesCardPaddingHorizontal
import app.msgr.android.ui.theme.storiesCardPaddingVertical
import app.msgr.android.ui.theme.storiesCardRadius
import app.msgr.android.ui.theme.storiesName
import app.msgr.android.ui.theme.storiesRowGap
import app.msgr.android.ui.theme.storiesTintGreen

/**
 * The My story card (MSGR-23.2-ANDROID, split by MSGR-23.18-ANDROID). With no unexpired own story it is the artboard's
 * dashed avatar with the plus badge and the whole card opens the composer ([StoriesActions.onMyStory]). With one
 * ([StoriesUi.ownStoryCount] above 0) the avatar is the newest story's preview inside a solid circular accent ring with
 * no plus, and the card splits its taps: the avatar opens the viewer on my own stories
 * ([StoriesActions.onOpenMyStory]) while the rest of the card still opens the composer to add another.
 */
@Composable
internal fun MyStoryCard(
    ui: StoriesUi,
    actions: StoriesActions,
) {
    val onClick = actions.onMyStory
    val active = ui.ownStoryCount > 0
    // With the avatar its own target, the card's press is only a press on the card's own clickable: a bare pressFill
    // watches every pointer down on its bounds, the avatar's included, and would grow the card around it.
    val cardPress = remember { MutableInteractionSource() }
    val split = active && actions.onOpenMyStory != null
    val addLabel = if (active) stringResource(R.string.stories_add_to_my_story) else null
    Row(
        modifier =
        Modifier
            .padding(
                start = MsgrDimens.storiesCardMarginHorizontal,
                top = MsgrDimens.storiesCardMarginTop,
                end = MsgrDimens.storiesCardMarginHorizontal,
                bottom = MsgrDimens.storiesCardMarginBottom,
            ).fillMaxWidth()
            // MSGR-27.18-ANDROID: the neutral fade while enabled; disabled (onClick null) stays the flat surface.
            // MSGR-27.5-ANDROID: drawn as the card's press surface, so it grows 1dp outside the card while held.
            .pressFill(
                if (onClick != null) neutralFillBrush() else SolidColor(MsgrColors.surface),
                RoundedCornerShape(MsgrDimens.storiesCardRadius),
                interactions = if (split) cardPress else null,
                enabled = onClick != null,
            )
            // While a story is active the card's own action is "add another", so TalkBack names it apart from the
            // avatar's "View my story".
            .cardAction(onClick, addLabel, cardPress.takeIf { split })
            .testTag(StoriesTags.MY_STORY)
            .padding(
                horizontal = MsgrDimens.storiesCardPaddingHorizontal,
                vertical = MsgrDimens.storiesCardPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storiesRowGap),
    ) {
        if (active) ActiveStoryAvatar(ui, actions.onOpenMyStory) else PlainStoryAvatar(ui.selfInitials)
        NameAndMeta(
            name = stringResource(R.string.stories_my_story),
            meta = if (!active) {
                stringResource(R.string.stories_tap_to_add)
            } else {
                pluralStringResource(R.plurals.story_media_posted_count, ui.ownStoryCount, ui.ownStoryCount)
            },
        )
    }
}

/**
 * The card's own action (the composer). With a [press] source of its own the card's fill follows only presses on this
 * clickable, so one on the avatar's target above it leaves the card alone.
 */
@Composable
private fun Modifier.cardAction(
    onClick: (() -> Unit)?,
    label: String?,
    press: MutableInteractionSource?,
): Modifier = if (press != null) {
    clickable(
        interactionSource = press,
        indication = LocalIndication.current,
        enabled = onClick != null,
        onClickLabel = label,
        role = Role.Button,
    ) { onClick?.invoke() }
} else {
    clickable(enabled = onClick != null, onClickLabel = label, role = Role.Button) { onClick?.invoke() }
}

/**
 * The avatar with no own story: the dashed placeholder and its plus badge, which sits at the image's bottom-left
 * (bottom-start; MSGR-23.18-ANDROID's criterion).
 */
@Composable
private fun PlainStoryAvatar(initials: String) {
    Box(modifier = Modifier.size(MsgrDimens.storiesAvatarSize)) {
        StoryAvatar(
            initials = initials,
            tint = MsgrColors.storiesTintGreen,
            ink = MsgrColors.accent,
            fresh = false,
            mine = true,
        )
        PlusBadge(Modifier.align(Alignment.BottomStart))
    }
}

/**
 * The avatar while an own story is active: a solid accent circle ([activeStoryRing]) around the newest story's preview,
 * inset and clipped to a circle so the ring stays visible; a preview that is not decoded (yet, or at all) is the
 * initials tile in the same circle. With [onOpen] it is its own tap target — it owns its press, so the card around it
 * does not answer — named "View my story"; the tap is consumed, so the card's composer action never fires for it.
 */
@Composable
private fun ActiveStoryAvatar(
    ui: StoriesUi,
    onOpen: (() -> Unit)?,
) {
    val source = remember { MutableInteractionSource() }
    val target =
        if (onOpen != null) {
            val description = stringResource(R.string.stories_view_my_story)
            Modifier
                .pressRaised(CircleShape, interactions = source)
                .clickable(
                    interactionSource = source,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onOpen,
                )
                .semantics { contentDescription = description }
        } else {
            Modifier
        }
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.storiesAvatarSize)
            .then(target)
            .activeStoryRing(MsgrColors.accent)
            .testTag(StoriesTags.MY_STORY_IMAGE),
        contentAlignment = Alignment.Center,
    ) {
        val preview = ui.ownStoryThumbnail
        val inside =
            Modifier
                .padding(MsgrDimens.storiesActivePreviewInset)
                .fillMaxSize()
                .clip(CircleShape)
        if (preview != null) {
            Image(
                bitmap = preview,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = inside,
            )
        } else {
            Box(
                modifier = inside.background(MsgrColors.storiesTintGreen).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(text = ui.selfInitials, style = MsgrTypography.storiesName, color = MsgrColors.accent)
            }
        }
    }
}

/** The 24 dp accent plus badge, 4 dp past the avatar's bottom-start corner, ringed in the surface. Decorative. */
@Composable
private fun PlusBadge(modifier: Modifier) {
    Box(
        modifier =
        modifier
            .offset(x = -MsgrDimens.storiesBadgeOffset, y = MsgrDimens.storiesBadgeOffset)
            .size(MsgrDimens.storiesBadgeSize)
            .clip(RoundedCornerShape(MsgrDimens.storiesBadgeRadius))
            .background(accentFillBrush())
            .border(
                MsgrDimens.storiesBadgeBorder,
                MsgrColors.surface,
                RoundedCornerShape(MsgrDimens.storiesBadgeRadius),
            )
            // Decorative for TalkBack, but findable: the tag survives the cleared semantics.
            .clearAndSetSemantics { testTag = StoriesTags.MY_STORY_PLUS },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = StoriesIcons.plus, contentDescription = null, tint = MsgrColors.onAccent)
    }
}
