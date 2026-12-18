package app.msgr.android.ui.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.addMembersGlyph
import app.msgr.android.ui.theme.addMembersPillCorner
import app.msgr.android.ui.theme.addMembersPillEnd
import app.msgr.android.ui.theme.addMembersPillGap
import app.msgr.android.ui.theme.addMembersPillStart
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.core.groups.GroupInfoState

/**
 * Group info (MSGR-6.2-ANDROID), exactly as the Group artboard draws it: the header (back "Back to chats", "Edit"), the
 * 68dp initials avatar with the name and "<N> members · <description>", the four action chips (Call — disabled, group
 * calls are a discovery item —, Mentions, Search, Poll — disabled, "Coming soon"), the Permissions card, the Invite
 * link / Disappearing messages card, the Members list (admins see "<N> requests" on top), "Leave group" and, for an
 * admin, "Disband group" (MSGR-33.3-ANDROID; its progress and failure in [disband]). Stateless but for its own menus
 * and dialogs: [state] comes from :core's GroupInfoRules, [inviteUrl] is the shareable link once one exists, and every
 * decision goes to [actions]. Every row is one semantics node at least 44dp tall.
 *
 * MSGR-33.6-ANDROID: [screenshotsAllowed] holds the accounts whose primary device allows screenshots; their member rows
 * carry the warning dot on the avatar. This account's own row and the group's own avatar never do.
 */
// detekt LongParameterList: the state, its link and actions, the modifier and the two optional overlays (disband,
// screenshot flags), each a separate input of one stateless screen.
@Suppress("LongParameterList")
@Suppress("LongParameterList")
@Composable
fun GroupInfoScreen(
    state: GroupInfoState,
    inviteUrl: String?,
    actions: GroupInfoActions,
    modifier: Modifier = Modifier,
    disband: DisbandUi = DisbandUi(),
    screenshotsAllowed: Set<String> = emptySet(),
    screenshots: GroupScreenshotUi = GroupScreenshotUi(),
) {
    LazyColumn(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(GroupInfoTags.ROOT),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.groupScreenGap),
        contentPadding = PaddingValues(bottom = MsgrDimens.leaveButtonBottom),
    ) {
        item(key = "header") { Header(state.editEnabled, actions) }
        item(key = "identity") { Identity(state) }
        item(key = "chips") { ActionChips(actions) }
        item(key = "permissions") { PermissionsSection(state, actions, screenshots) }
        item(key = "card") { LinkAndTimerCard(state, inviteUrl, actions) }
        item(key = "members") { MembersHeader(state.canAddMembers, actions::onAddMembers) }
        if (state.pendingRequests.isNotEmpty()) item(key = "requests") { RequestsRow(state.pendingRequests, actions) }
        items(state.members, key = { it.aci }) { member ->
            MemberRow(member, actions, screenshotsAllowed = !member.self && member.aci in screenshotsAllowed)
        }
        if (state.canLeave) item(key = "leave") { LeaveButton(state.title, actions::onLeave) }
        if (state.canDisband) item(key = "disband") { DisbandButton(state.title, disband.busy, actions::onDisband) }
    }
    if (disband.busy) DisbandDialog(state.title, busy = true, onConfirm = {}, onCancel = {})
    disband.error?.let { DisbandErrorDialog(it, actions::onDisbandErrorClosed) }
}

@Composable
private fun Header(
    editEnabled: Boolean,
    actions: GroupInfoActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.groupHeaderHeight)
            .padding(horizontal = MsgrDimens.groupHeaderPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MinTouchTarget)
                .clickable(role = Role.Button, onClick = actions::onBack)
                .testTag(GroupInfoTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(GroupIcons.back, contentDescription = stringResource(R.string.group_back), tint = MsgrColors.text)
        }
        Box(
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(enabled = editEnabled, role = Role.Button, onClick = actions::onEdit)
                .alpha(if (editEnabled) 1f else DISABLED_CONTENT_ALPHA)
                .padding(horizontal = MsgrDimens.groupEditPadding)
                .testTag(GroupInfoTags.EDIT),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.group_edit), style = MsgrTypography.bodyStrong, color = MsgrColors.accent)
        }
    }
}

/** The 68dp initials avatar, the name and "<N> members · <description>". */
@Composable
private fun Identity(state: GroupInfoState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.screenHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupIdentityGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.groupAvatarSize)
                .clip(RoundedCornerShape(MsgrDimens.groupAvatarCorner))
                .background(MsgrColors.groupAvatarTile),
            contentAlignment = Alignment.Center,
        ) {
            Text(state.initials, style = MsgrTypography.groupInitials, color = MsgrColors.warn)
        }
        Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.groupTitleGap)) {
            Text(
                text = state.title,
                style = MsgrTypography.screenTitle,
                color = MsgrColors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }.testTag(GroupInfoTags.TITLE),
            )
            val members =
                if (state.description.isBlank()) {
                    pluralStringResource(R.plurals.group_member_count, state.memberCount, state.memberCount)
                } else {
                    pluralStringResource(
                        R.plurals.group_member_count_description,
                        state.memberCount,
                        state.memberCount,
                        state.description,
                    )
                }
            Text(
                text = members,
                style = MsgrTypography.body,
                color = MsgrColors.muted,
                modifier = Modifier.testTag(GroupInfoTags.SUBTITLE),
            )
        }
    }
}

/**
 * "MEMBERS" and, when addMembers admits the caller ([canAdd], MSGR-6.4-ANDROID), the artboard's "Add members" pill at
 * its end: 44dp tall, accent text and person-plus glyph on the dark accent tint. Absent — not disabled — otherwise.
 */
@Composable
private fun MembersHeader(
    canAdd: Boolean,
    onAdd: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (canAdd) MinTouchTarget else MsgrDimens.groupSectionHeaderHeight)
            .padding(end = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionTitle(stringResource(R.string.group_members), Modifier.weight(1f))
        if (!canAdd) return@Row
        Row(
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clip(RoundedCornerShape(MsgrDimens.addMembersPillCorner))
                .background(MsgrColors.addMembersPill)
                .clickable(role = Role.Button, onClick = onAdd)
                .padding(start = MsgrDimens.addMembersPillStart, end = MsgrDimens.addMembersPillEnd)
                .testTag(GroupInfoTags.ADD_MEMBERS),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.addMembersPillGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                GroupIcons.addPerson,
                contentDescription = null,
                tint = MsgrColors.accent,
                modifier = Modifier.size(MsgrDimens.addMembersGlyph),
            )
            val label = stringResource(R.string.group_add_members)
            Text(label, style = MsgrTypography.bodyStrong, color = MsgrColors.accent)
        }
    }
}

/** Call (disabled), Mentions, Search and Poll (disabled, "Coming soon"): a 4-column grid of 60dp chips. */
@Composable
private fun ActionChips(actions: GroupInfoActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.groupChipTopPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupChipGap),
    ) {
        val soon = stringResource(R.string.group_coming_soon)
        val chip = Modifier.weight(1f)
        Chip(GroupIcons.call, stringResource(R.string.group_chip_call), soon, GroupInfoTags.CHIP_CALL, chip, null)
        val mentions = stringResource(R.string.group_chip_mentions)
        Chip(GroupIcons.mentions, mentions, null, GroupInfoTags.CHIP_MENTIONS, chip, actions::onMentions)
        val search = stringResource(R.string.group_chip_search)
        Chip(GroupIcons.search, search, null, GroupInfoTags.CHIP_SEARCH, chip, actions::onSearch)
        Chip(GroupIcons.poll, stringResource(R.string.group_chip_poll), soon, GroupInfoTags.CHIP_POLL, chip, null)
    }
}

/** One chip; a null [onClick] draws it disabled, its [disabledNote] ("Coming soon") read as its state. */
// detekt LongParameterList: a chip's glyph, label, note, tag, placement and action, each distinct.
@Suppress("LongParameterList")
@Composable
private fun Chip(
    icon: ImageVector,
    label: String,
    disabledNote: String?,
    tag: String,
    modifier: Modifier,
    onClick: (() -> Unit)?,
) {
    Column(
        modifier =
        modifier
            .height(MsgrDimens.groupChipHeight)
            .clip(RoundedCornerShape(MsgrDimens.groupChipCorner))
            // MSGR-27.18-ANDROID: an enabled chip is the neutral fade; a disabled one (onClick null) stays flat.
            .then(
                if (onClick != null) {
                    Modifier.background(neutralFillBrush())
                } else {
                    Modifier.background(MsgrColors.surface)
                },
            ).clickable(enabled = onClick != null, role = Role.Button, onClick = { onClick?.invoke() })
            .semantics(mergeDescendants = true) {
                if (onClick == null && disabledNote != null) stateDescription = disabledNote
            }.alpha(if (onClick == null) DISABLED_CONTENT_ALPHA else 1f)
            .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.groupChipInnerGap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MsgrColors.text)
        Text(label, style = MsgrTypography.caption, color = MsgrColors.text)
    }
}
