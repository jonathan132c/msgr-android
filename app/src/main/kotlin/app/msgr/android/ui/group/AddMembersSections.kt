@file:Suppress("TooManyFunctions")

package app.msgr.android.ui.group

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.msgr.android.R
import app.msgr.android.ui.theme.ALREADY_MEMBER_ALPHA
import app.msgr.android.ui.theme.LocalScreenshotFlags
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.VerifiedBadge
import app.msgr.android.ui.theme.accentFillOr
import app.msgr.android.ui.theme.addMembersBarBottom
import app.msgr.android.ui.theme.addMembersBarGap
import app.msgr.android.ui.theme.addMembersBarTop
import app.msgr.android.ui.theme.addMembersBox
import app.msgr.android.ui.theme.addMembersBoxBorder
import app.msgr.android.ui.theme.addMembersBoxCorner
import app.msgr.android.ui.theme.addMembersChipEnd
import app.msgr.android.ui.theme.addMembersChipGlyph
import app.msgr.android.ui.theme.addMembersChipStart
import app.msgr.android.ui.theme.addMembersChipTile
import app.msgr.android.ui.theme.addMembersChipTileCorner
import app.msgr.android.ui.theme.addMembersChipsTop
import app.msgr.android.ui.theme.addMembersLineGap
import app.msgr.android.ui.theme.addMembersRowGap
import app.msgr.android.ui.theme.addMembersRowHeight
import app.msgr.android.ui.theme.addMembersSearchTop
import app.msgr.android.ui.theme.addMembersTabCorner
import app.msgr.android.ui.theme.addMembersTabsBottom
import app.msgr.android.ui.theme.addMembersTabsCorner
import app.msgr.android.ui.theme.addMembersTabsInset
import app.msgr.android.ui.theme.addMembersTabsTop
import app.msgr.android.ui.theme.addMembersTick
import app.msgr.android.ui.theme.addMembersTile
import app.msgr.android.ui.theme.addMembersTileCorner
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.verifiedBadgeOffsetOn
import app.msgr.android.ui.theme.verifiedBadgeSizeOn
import app.msgr.core.groups.AddMembersLine
import app.msgr.core.groups.AddMembersRow

// The AddMembers artboard's blocks (MSGR-6.4-ANDROID), top to bottom; the sheet and the done state are in
// AddMembersOverlays. detekt TooManyFunctions (file-level suppression above): one composable per artboard block.

/** "Back to group info", "Add members" and "<group> · <N> members". */
@Composable
internal fun AddMembersHeader(
    groupName: String,
    memberCount: Int,
    onBack: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MinTouchTarget)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(AddMembersTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            val back = stringResource(R.string.add_members_back)
            Icon(GroupIcons.back, contentDescription = back, tint = MsgrColors.text)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.add_members_title),
                style = MsgrTypography.backupsTitle,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = pluralStringResource(R.plurals.add_members_subtitle, memberCount, groupName, memberCount),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(AddMembersTags.SUBTITLE),
            )
        }
    }
}

/** "Search name or username": filters both lists on this device; the field has no network path at all. */
@Composable
internal fun AddMembersSearch(
    query: String,
    onQuery: (String) -> Unit,
) {
    val label = stringResource(R.string.add_members_search)
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = MsgrTypography.body.copy(color = MsgrColors.text),
        cursorBrush = SolidColor(MsgrColors.accent),
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.addMembersSearchTop,
            ).semantics { contentDescription = label }
            .testTag(AddMembersTags.SEARCH),
        decorationBox = { field ->
            Row(
                modifier =
                Modifier
                    .heightIn(min = MsgrDimens.searchHeight)
                    .clip(RoundedCornerShape(MsgrDimens.searchCorner))
                    .background(MsgrColors.surface)
                    .padding(horizontal = MsgrDimens.searchInnerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.searchIconGap),
            ) {
                Icon(
                    GroupIcons.search,
                    contentDescription = null,
                    tint = MsgrColors.muted,
                    modifier = Modifier.size(MsgrDimens.searchIconSize),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(label, style = MsgrTypography.body, color = MsgrColors.muted)
                    field()
                }
            }
        },
    )
}

/** The selection as removable chips ("Remove Mara"), 36dp pills inside 44dp targets, scrolling sideways. */
@Composable
internal fun SelectedChips(
    chips: List<AddMembersChip>,
    onRemove: (String) -> Unit,
) {
    val label = stringResource(R.string.add_members_selected)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.addMembersChipsTop,
            ).semantics { contentDescription = label }
            .testTag(AddMembersTags.CHIPS),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { chip ->
            val remove = stringResource(R.string.add_members_remove, chip.shortName)
            Box(
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clickable(role = Role.Button, onClick = { onRemove(chip.aci) })
                    .semantics { contentDescription = remove }
                    .testTag(AddMembersTags.chip(chip.aci)),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier =
                    Modifier
                        .height(MsgrDimens.chipHeight)
                        .clip(RoundedCornerShape(MsgrDimens.chipCorner))
                        .background(MsgrColors.addMembersPill)
                        .padding(start = MsgrDimens.addMembersChipStart, end = MsgrDimens.addMembersChipEnd)
                        .clearAndSetSemantics {},
                    horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chipGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PersonTile(
                        chip.initials,
                        MsgrDimens.addMembersChipTile,
                        MsgrDimens.addMembersChipTileCorner,
                        chip.aci in LocalScreenshotFlags.current,
                    )
                    Text(chip.shortName, style = MsgrTypography.body, color = MsgrColors.text)
                    Icon(
                        GroupIcons.remove,
                        contentDescription = null,
                        tint = MsgrColors.muted,
                        modifier = Modifier.size(MsgrDimens.addMembersChipGlyph),
                    )
                }
            }
        }
    }
}

/** "Recent chats" / "Contacts": two equal tabs in a 16dp-cornered track, the open one on [MsgrColors.surface2]. */
@Composable
internal fun AddMembersTabs(
    tab: AddMembersTab,
    onTab: (AddMembersTab) -> Unit,
) {
    val label = stringResource(R.string.add_members_tabs)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.addMembersTabsTop,
                bottom = MsgrDimens.addMembersTabsBottom,
            ).clip(RoundedCornerShape(MsgrDimens.addMembersTabsCorner))
            .background(MsgrColors.surface)
            .padding(MsgrDimens.addMembersTabsInset)
            .semantics { contentDescription = label }
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersTabsInset),
    ) {
        val recent = stringResource(R.string.add_members_tab_recent)
        Tab(recent, tab == AddMembersTab.Recent, AddMembersTags.TAB_RECENT) { onTab(AddMembersTab.Recent) }
        val contacts = stringResource(R.string.add_members_tab_contacts)
        Tab(contacts, tab == AddMembersTab.Contacts, AddMembersTags.TAB_CONTACTS) { onTab(AddMembersTab.Contacts) }
    }
}

@Composable
private fun RowScope.Tab(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .weight(1f)
            .heightIn(min = MinTouchTarget)
            .clip(RoundedCornerShape(MsgrDimens.addMembersTabCorner))
            .background(if (selected) MsgrColors.surface2 else MsgrColors.surface)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MsgrTypography.bodyStrong, color = if (selected) MsgrColors.text else MsgrColors.muted)
    }
}

/**
 * One 64dp checkbox row: initials tile, name, second line, the box. A member already in the group is checked, dimmed
 * and disabled ("Already in this group"), so a tap changes nothing.
 */
@Composable
internal fun PersonRow(
    row: AddMembersRow,
    onToggle: (String) -> Unit,
) {
    // MSGR-27.2-ANDROID: the row's presses also grow its checked box.
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.addMembersRowHeight)
            .toggleable(
                value = row.checked,
                interactionSource = interactions,
                indication = LocalIndication.current,
                enabled = row.enabled,
                role = Role.Checkbox,
                onValueChange = { onToggle(row.aci) },
            ).alpha(if (row.enabled) 1f else ALREADY_MEMBER_ALPHA)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(AddMembersTags.row(row.aci)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // MSGR-30.2-ANDROID: the chat list's badge placement, scaled to this tile; the wrapper does not clip it.
        Box {
            val tile = MsgrDimens.addMembersTile
            val allowed = row.aci in LocalScreenshotFlags.current
            PersonTile(row.initials, tile, MsgrDimens.addMembersTileCorner, allowed)
            if (row.verified) {
                val overhang = MsgrDimens.verifiedBadgeOffsetOn(tile)
                VerifiedBadge(
                    size = MsgrDimens.verifiedBadgeSizeOn(tile),
                    contentDescription = stringResource(R.string.conversation_verified),
                    modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = overhang, y = overhang)
                        .testTag(AddMembersTags.verifiedBadge(row.aci)),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersLineGap),
        ) {
            Text(
                row.name,
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                lineText(row.line),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CheckBox(row.checked, interactions)
    }
}

/** A row's second line, from :core's fact. */
@Composable
private fun lineText(line: AddMembersLine): String = stringResource(
    when (line) {
        AddMembersLine.MessagedToday -> R.string.add_members_messaged_today
        AddMembersLine.MessagedYesterday -> R.string.add_members_messaged_yesterday
        AddMembersLine.MessagedThisWeek -> R.string.add_members_messaged_this_week
        AddMembersLine.MessagedLastWeek -> R.string.add_members_messaged_last_week
        AddMembersLine.MessagedEarlier -> R.string.add_members_messaged_earlier
        AddMembersLine.InYourContacts -> R.string.add_members_in_contacts
        AddMembersLine.AlreadyInGroup -> R.string.add_members_already
    },
)

/** A person's initials tile (Group info's member colors). */
@Composable
internal fun PersonTile(
    initials: String,
    size: Dp,
    corner: Dp,
    screenshotsAllowed: Boolean = false,
) {
    // MSGR-33.6-ANDROID: the shared PersonAvatar; the dot sits beside the tile, outside its cleared semantics.
    PersonAvatar(size = size, screenshotsAllowed = screenshotsAllowed) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(corner))
                .background(MsgrColors.memberAvatarTile)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(initials, style = MsgrTypography.initials, color = MsgrColors.memberAvatarText)
        }
    }
}

/**
 * The row's 24dp box: the accent fade (MSGR-27.11-ANDROID) with the tick when checked, a ring otherwise. Drawing
 * only; also New group's candidate rows. Given the row's [press], a checked fill grows 1dp with it (MSGR-27.2-ANDROID).
 */
@Composable
internal fun CheckBox(
    checked: Boolean,
    press: InteractionSource? = null,
) {
    val shape = RoundedCornerShape(MsgrDimens.addMembersBoxCorner)
    val fill = accentFillOr(checked, MsgrColors.background)
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.addMembersBox)
            .then(
                if (checked && press != null) {
                    Modifier.pressFill(fill, shape, press)
                } else {
                    Modifier.clip(shape).background(fill)
                },
            ).border(MsgrDimens.addMembersBoxBorder, accentFillOr(checked, MsgrColors.checkboxOff), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                GroupIcons.check,
                contentDescription = null,
                tint = MsgrColors.onAccent,
                modifier = Modifier.size(MsgrDimens.addMembersTick),
            )
        }
    }
}

/**
 * The Contacts tab without READ_CONTACTS: why, and "Find contacts" — MSGR-2.8's in-context request — instead of a
 * list. Nothing here reads the address book.
 */
@Composable
internal fun FindContacts(onFind: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MsgrDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersBarGap),
    ) {
        Text(
            stringResource(R.string.add_members_find_contacts_body),
            style = MsgrTypography.body,
            color = MsgrColors.muted,
        )
        AddMembersButton(
            label = stringResource(R.string.add_members_find_contacts),
            primary = true,
            tag = AddMembersTags.FIND_CONTACTS,
            onClick = onFind,
        )
    }
}

/** The rule, a failed add's message (and Retry), the history note and the 52dp Add button. */
@Composable
internal fun AddMembersBottomBar(
    ui: AddMembersUi,
    actions: AddMembersActions,
) {
    HorizontalDivider(thickness = MsgrDimens.groupRowDivider, color = MsgrColors.surface2)
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.addMembersBarTop,
                bottom = MsgrDimens.addMembersBarBottom,
            ),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersBarGap),
    ) {
        ui.problem?.let { Problem(it, actions::onRetry) }
        Text(
            stringResource(R.string.add_members_history_note),
            style = MsgrTypography.caption,
            color = MsgrColors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        val count = ui.selectedCount
        val label =
            if (count == 0) {
                stringResource(R.string.add_members_select)
            } else {
                pluralStringResource(R.plurals.add_members_add, count, count)
            }
        AddMembersButton(
            label = label,
            primary = true,
            tag = AddMembersTags.ADD,
            enabled = count > 0 && !ui.busy,
            onClick = actions::onAdd,
        )
    }
}

/** "Only admins can add members now" (selection kept), or a failure with Retry; announced politely. */
@Composable
private fun Problem(
    problem: AddMembersProblem,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(AddMembersTags.PROBLEM),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersBarGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text =
            when (problem) {
                AddMembersProblem.NotAllowed -> stringResource(R.string.add_members_not_allowed)
                AddMembersProblem.Failed -> stringResource(R.string.add_members_failed)
            }
        Text(
            text,
            style = MsgrTypography.caption,
            color = MsgrColors.warn,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (problem == AddMembersProblem.Failed) {
            Box(
                modifier =
                Modifier
                    .heightIn(min = MinTouchTarget)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = MsgrDimens.groupEditPadding)
                    .testTag(AddMembersTags.RETRY),
                contentAlignment = Alignment.Center,
            ) {
                val retry = stringResource(R.string.add_members_retry)
                Text(retry, style = MsgrTypography.bodyStrong, color = MsgrColors.accent)
            }
        }
    }
}
