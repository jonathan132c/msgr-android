package app.msgr.android.ui.stories

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import app.msgr.android.R
import app.msgr.android.ui.camera.CameraSources
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.STORIES_FOOTER_LINE_HEIGHT
import app.msgr.android.ui.theme.STORIES_VIEWED_ALPHA
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.storiesAvatarSize
import app.msgr.android.ui.theme.storiesBadgeBorder
import app.msgr.android.ui.theme.storiesBadgeOffset
import app.msgr.android.ui.theme.storiesBadgeRadius
import app.msgr.android.ui.theme.storiesBadgeSize
import app.msgr.android.ui.theme.storiesButtonGap
import app.msgr.android.ui.theme.storiesButtonRadius
import app.msgr.android.ui.theme.storiesButtonSize
import app.msgr.android.ui.theme.storiesCardMarginBottom
import app.msgr.android.ui.theme.storiesCardMarginHorizontal
import app.msgr.android.ui.theme.storiesCardMarginTop
import app.msgr.android.ui.theme.storiesCardPaddingHorizontal
import app.msgr.android.ui.theme.storiesCardPaddingVertical
import app.msgr.android.ui.theme.storiesCardRadius
import app.msgr.android.ui.theme.storiesFooterGap
import app.msgr.android.ui.theme.storiesFooterTop
import app.msgr.android.ui.theme.storiesHeaderHeight
import app.msgr.android.ui.theme.storiesHorizontalPadding
import app.msgr.android.ui.theme.storiesLockSize
import app.msgr.android.ui.theme.storiesMeta
import app.msgr.android.ui.theme.storiesName
import app.msgr.android.ui.theme.storiesRowGap
import app.msgr.android.ui.theme.storiesRowHeight
import app.msgr.android.ui.theme.storiesSection
import app.msgr.android.ui.theme.storiesSectionBottom
import app.msgr.android.ui.theme.storiesSectionTop
import app.msgr.android.ui.theme.storiesTextGap
import app.msgr.android.ui.theme.storiesTintGreen

/**
 * What the Stories tab draws (MSGR-23.2-ANDROID): this account's initials for the My story card, and the New and
 * Viewed rows, already ordered by :core's StoryFormat.
 */
data class StoriesUi(
    val selfInitials: String,
    val fresh: List<StoryRowUi>,
    val viewed: List<StoryRowUi>,
    val ownStoryCount: Int = 0,
    val ownStoryThumbnail: ImageBitmap? = null,
) {
    /** No row at all: "No stories yet" under the card. */
    val isEmpty: Boolean get() = fresh.isEmpty() && viewed.isEmpty()
}

/**
 * One row: [key] (the owner's aci or group id), the [title] and [initials], the [meta] line, its accessibility [label]
 * ("View <Name>’s story, <meta>") and the avatar's [tint] / [ink].
 */
data class StoryRowUi(
    val key: String,
    val title: String,
    val initials: String,
    val meta: String,
    val label: String,
    val tint: Color,
    val ink: Color,
    /** The person whose story this is, for the screenshot warning dot (MSGR-33.6-ANDROID); null for a group story. */
    val personAci: String? = null,
)

/**
 * The tab's actions. Each is null until the ticket that owns it registers its route — the compose buttons and the
 * card by MSGR-23.8-ANDROID, the rows by the viewer (MSGR-23.11-ANDROID) — and a null action draws its control disabled
 * (buttons, card) or not clickable (rows).
 */
data class StoriesActions(
    val onNewTextStory: (() -> Unit)? = null,
    val onNewPhotoStory: (() -> Unit)? = null,
    val onCamera: (() -> Unit)? = null,
    val onMyStory: (() -> Unit)? = null,
    val onOpen: ((key: String) -> Unit)? = null,
)

/**
 * The Stories tab per the Stories artboard (design/msgr/Stories.dc.html; every value in ui/theme/StoriesDimens.kt).
 * Stateless: renders [ui] and reports through [actions]; a null [ui] (msgr.db still opening) draws the header alone,
 * so the tab's title is there from its first frame. The rings are decorative (no semantics); each row is one node
 * whose description is its label.
 */
@Composable
fun StoriesScreen(
    ui: StoriesUi?,
    modifier: Modifier = Modifier,
    actions: StoriesActions = StoriesActions(),
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(StoriesTags.ROOT),
    ) {
        StoriesHeader(actions)
        if (ui != null) StoriesBody(ui, actions)
    }
}

@Composable
private fun StoriesBody(
    ui: StoriesUi,
    actions: StoriesActions,
) {
    Column {
        MyStoryCard(ui, actions.onMyStory)
        if (ui.isEmpty) {
            Text(
                text = stringResource(R.string.stories_empty),
                style = MsgrTypography.storiesMeta,
                color = MsgrColors.muted,
                modifier =
                Modifier
                    .padding(
                        horizontal = MsgrDimens.storiesHorizontalPadding,
                        vertical = MsgrDimens.storiesSectionTop,
                    ).testTag(StoriesTags.EMPTY),
            )
        }
        StorySection(R.string.stories_section_new, StoriesTags.SECTION_NEW, ui.fresh, true, actions.onOpen)
        StorySection(R.string.stories_section_viewed, StoriesTags.SECTION_VIEWED, ui.viewed, false, actions.onOpen)
        StoriesFooter()
    }
}

@Composable
private fun StoriesHeader(actions: StoriesActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.storiesHeaderHeight)
            .padding(horizontal = MsgrDimens.storiesHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.stories_title),
            style = MsgrTypography.display,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storiesButtonGap)) {
            HeaderButton(
                icon = StoriesIcons.textStory,
                description = stringResource(R.string.stories_new_text),
                onClick = actions.onNewTextStory,
                tag = StoriesTags.NEW_TEXT,
            )
            CameraSources(actions.onCamera, actions.onNewPhotoStory) { open ->
                HeaderButton(
                    icon = StoriesIcons.photoStory,
                    description = stringResource(R.string.stories_new_photo),
                    onClick = open,
                    tag = StoriesTags.NEW_PHOTO,
                )
            }
        }
    }
}

/**
 * A 44 dp button on the neutral fade (MSGR-27.18-ANDROID); disabled (and so announced) while [onClick] is null.
 * MSGR-27.5-ANDROID: the fade is its press surface, grown 1dp while held, with no clip before it to cut the growth.
 */
@Composable
private fun HeaderButton(
    icon: ImageVector,
    description: String,
    onClick: (() -> Unit)?,
    tag: String,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.storiesButtonSize)
            // A disabled button (onClick null) stays the flat surface and never grows.
            .pressFill(
                if (onClick != null) neutralFillBrush() else SolidColor(MsgrColors.surface),
                RoundedCornerShape(MsgrDimens.storiesButtonRadius),
                enabled = onClick != null,
            )
            .clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MsgrColors.text)
    }
}

@Composable
private fun MyStoryCard(
    ui: StoriesUi,
    onClick: (() -> Unit)?,
) {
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
                enabled = onClick != null,
            )
            .clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }
            .testTag(StoriesTags.MY_STORY)
            .padding(
                horizontal = MsgrDimens.storiesCardPaddingHorizontal,
                vertical = MsgrDimens.storiesCardPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storiesRowGap),
    ) {
        Box(modifier = Modifier.size(MsgrDimens.storiesAvatarSize)) {
            StoryAvatar(
                initials = ui.selfInitials,
                tint = MsgrColors.storiesTintGreen,
                ink = MsgrColors.accent,
                fresh = false,
                mine = true,
            )
            val preview = ui.ownStoryThumbnail
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(androidx.compose.foundation.shape.CircleShape),
                )
            }
            if (ui.ownStoryCount == 0) PlusBadge(Modifier.align(Alignment.BottomEnd))
        }
        NameAndMeta(
            name = stringResource(R.string.stories_my_story),
            meta = if (ui.ownStoryCount == 0) {
                stringResource(R.string.stories_tap_to_add)
            } else {
                pluralStringResource(R.plurals.story_media_posted_count, ui.ownStoryCount, ui.ownStoryCount)
            },
        )
    }
}

/** The 24 dp accent plus badge, 4 dp past the avatar's corner, ringed in the card's surface. Decorative. */
@Composable
private fun PlusBadge(modifier: Modifier) {
    Box(
        modifier =
        modifier
            .offset(x = MsgrDimens.storiesBadgeOffset, y = MsgrDimens.storiesBadgeOffset)
            .size(MsgrDimens.storiesBadgeSize)
            .clip(RoundedCornerShape(MsgrDimens.storiesBadgeRadius))
            .background(accentFillBrush())
            .border(
                MsgrDimens.storiesBadgeBorder,
                MsgrColors.surface,
                RoundedCornerShape(MsgrDimens.storiesBadgeRadius),
            ).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = StoriesIcons.plus, contentDescription = null, tint = MsgrColors.onAccent)
    }
}

@Composable
private fun StorySection(
    @StringRes title: Int,
    tag: String,
    rows: List<StoryRowUi>,
    fresh: Boolean,
    onOpen: ((String) -> Unit)?,
) {
    if (rows.isEmpty()) return
    Text(
        text = stringResource(title).uppercase(),
        style = MsgrTypography.storiesSection,
        color = MsgrColors.muted,
        modifier =
        Modifier
            .padding(
                start = MsgrDimens.storiesHorizontalPadding,
                top = MsgrDimens.storiesSectionTop,
                end = MsgrDimens.storiesHorizontalPadding,
                bottom = MsgrDimens.storiesSectionBottom,
            ).semantics { heading() }
            .testTag(tag),
    )
    rows.forEach { row -> StoryRow(row, fresh, onOpen) }
}

@Composable
private fun StoryRow(
    row: StoryRowUi,
    fresh: Boolean,
    onOpen: ((String) -> Unit)?,
) {
    val open = onOpen?.let { { it(row.key) } }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.storiesRowHeight)
            .then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = row.label }
            .testTag(StoriesTags.row(row.key))
            .alpha(if (fresh) 1f else STORIES_VIEWED_ALPHA)
            .padding(horizontal = MsgrDimens.storiesHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storiesRowGap),
    ) {
        StoryAvatar(
            initials = row.initials,
            tint = row.tint,
            ink = row.ink,
            fresh = fresh,
            personAci = row.personAci,
            dotTag = StoriesTags.screenshotDot(row.key),
        )
        NameAndMeta(name = row.title, meta = row.meta)
    }
}

@Composable
private fun NameAndMeta(
    name: String,
    meta: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.storiesTextGap)) {
        Text(
            text = name,
            style = MsgrTypography.storiesName,
            color = MsgrColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = meta,
            style = MsgrTypography.storiesMeta,
            color = MsgrColors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StoriesFooter() {
    Row(
        modifier =
        Modifier
            .padding(
                start = MsgrDimens.storiesHorizontalPadding,
                top = MsgrDimens.storiesFooterTop,
                end = MsgrDimens.storiesHorizontalPadding,
            ).testTag(StoriesTags.FOOTER),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.storiesFooterGap),
    ) {
        Icon(
            imageVector = StoriesIcons.lock,
            contentDescription = null,
            tint = MsgrColors.accent,
            modifier = Modifier.size(MsgrDimens.storiesLockSize),
        )
        Text(
            text = stringResource(R.string.stories_footer),
            style = MsgrTypography.storiesMeta.copy(lineHeight = STORIES_FOOTER_LINE_HEIGHT.em),
            color = MsgrColors.muted,
        )
    }
}
