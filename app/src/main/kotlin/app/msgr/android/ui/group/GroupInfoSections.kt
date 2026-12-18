@file:Suppress("TooManyFunctions")

package app.msgr.android.ui.group

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrSwitchVisual
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.MemberRowState
import app.msgr.core.groups.PermissionLevel
import app.msgr.core.groups.PermissionRowState
import java.util.Locale

// The Group artboard's sections (MSGR-6.2-ANDROID), below the header, identity block and chips of GroupInfoScreen.
// detekt TooManyFunctions (file-level suppression above): one composable per artboard section and row kind.

/** A section header ("PERMISSIONS", "MEMBERS"): drawn uppercase at 28dp, read in sentence case as a heading. */
@Composable
internal fun SectionTitle(
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
        modifier
            .fillMaxWidth()
            .height(MsgrDimens.groupSectionHeaderHeight)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .clearAndSetSemantics {
                text = AnnotatedString(label)
                heading()
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label.uppercase(Locale.getDefault()), style = MsgrTypography.sectionHeader, color = MsgrColors.muted)
    }
}

/** "Permissions": four 48dp rows in one card, each "Admins only" / "All members", a chooser for admins only. */
@Composable
internal fun PermissionsSection(
    state: GroupInfoState,
    actions: GroupInfoActions,
    screenshots: GroupScreenshotUi = GroupScreenshotUi(),
) {
    Column {
        SectionTitle(stringResource(R.string.group_permissions))
        Card {
            state.permissions.forEachIndexed { index, row ->
                if (index > 0) RowRule()
                PermissionRow(row, actions)
            }
            // MSGR-33.9-ANDROID: the group's screenshot requirement; a switch for admins, disabled for members.
            RowRule()
            GroupScreenshotRow(
                stored = state.blockScreenshotters,
                canChange = state.canChangeScreenshots,
                ui = screenshots,
                onToggle = actions::onBlockScreenshotters,
            )
        }
    }
}

@Composable
private fun PermissionRow(
    row: PermissionRowState,
    actions: GroupInfoActions,
) {
    var choosing by remember { mutableStateOf(false) }
    Box {
        ValueRow(
            label = stringResource(permissionLabel(row.permission)),
            value = stringResource(levelLabel(row.level)),
            height = MsgrDimens.groupPermissionRowHeight,
            enabled = row.enabled,
            tag = GroupInfoTags.permission(row.permission.name),
            onClick = { choosing = true },
        )
        DropdownMenu(
            expanded = choosing,
            onDismissRequest = { choosing = false },
            modifier = Modifier.testTag(GroupInfoTags.CHOOSER),
        ) {
            PermissionLevel.entries.forEach { level ->
                DropdownMenuItem(
                    text = { Text(stringResource(levelLabel(level)), style = MsgrTypography.body) },
                    onClick = {
                        choosing = false
                        if (level != row.level) actions.onPermission(row.permission, level)
                    },
                    // MSGR-27.2-ANDROID: Material's ripple is off, so each menu item takes the raised press.
                    modifier = Modifier.pressRaised(RectangleShape),
                )
            }
        }
    }
}

/**
 * The card under Permissions: "Invite link" ("Admin approval on/off"; for admins it opens the approval switch,
 * "Create link", Share and Copy) and "Disappearing messages" (the group timer, opening the picker).
 */
@Composable
internal fun LinkAndTimerCard(
    state: GroupInfoState,
    inviteUrl: String?,
    actions: GroupInfoActions,
) {
    var open by remember { mutableStateOf(false) }
    Card {
        val approval =
            if (state.inviteLinkApproval) R.string.group_invite_approval_on else R.string.group_invite_approval_off
        ValueRow(
            label = stringResource(R.string.group_invite_link),
            value = stringResource(approval),
            height = MsgrDimens.groupLinkRowHeight,
            enabled = state.manageInviteLink,
            tag = GroupInfoTags.INVITE_LINK,
            icon = GroupIcons.link,
            onClick = { open = !open },
        )
        if (open && state.manageInviteLink) InvitePanel(state.inviteLinkApproval, inviteUrl, actions)
        RowRule()
        val timer =
            if (state.timerSeconds > 0) {
                ConversationFormat.timerLabel(state.timerSeconds)
            } else {
                stringResource(R.string.group_disappearing_off)
            }
        ValueRow(
            label = stringResource(R.string.group_disappearing),
            value = timer,
            height = MsgrDimens.groupLinkRowHeight,
            enabled = state.timerEnabled,
            tag = GroupInfoTags.DISAPPEARING,
            icon = GroupIcons.timer,
            onClick = actions::onTimer,
        )
    }
}

/** The admin's invite-link controls: the approval switch, then Create link, Share and Copy. */
@Composable
private fun InvitePanel(
    approval: Boolean,
    inviteUrl: String?,
    actions: GroupInfoActions,
) {
    // MSGR-27.2-ANDROID: the approval row's presses also grow its on switch.
    val approvalPress = remember { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.groupRowPadding)) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MinTouchTarget)
                .toggleable(
                    value = approval,
                    interactionSource = approvalPress,
                    indication = LocalIndication.current,
                    role = Role.Switch,
                    onValueChange = actions::onApproval,
                )
                .testTag(GroupInfoTags.INVITE_APPROVAL),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.group_invite_approval),
                style = MsgrTypography.body,
                color = MsgrColors.text,
                modifier = Modifier.weight(1f),
            )
            // The shared switch drawing: Material's Switch cannot take the accent fade (MSGR-27.11-ANDROID).
            MsgrSwitchVisual(checked = approval, interactions = approvalPress)
        }
        inviteUrl?.let {
            Text(
                text = it,
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupChipGap)) {
            val linked = inviteUrl != null
            PanelButton(R.string.group_invite_create, GroupInfoTags.INVITE_CREATE, true, actions::onCreateLink)
            PanelButton(R.string.group_invite_share, GroupInfoTags.INVITE_SHARE, linked, actions::onShareLink)
            PanelButton(R.string.group_invite_copy, GroupInfoTags.INVITE_COPY, linked, actions::onCopyLink)
        }
    }
}

@Composable
private fun PanelButton(
    label: Int,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = MinTouchTarget).pressRaised(enabled = enabled).testTag(tag),
    ) {
        Text(stringResource(label), style = MsgrTypography.bodyStrong, color = MsgrColors.accent)
    }
}

/** An admin's "<N> requests" row on top of the members list; it opens the pending joins with Approve / Reject. */
@Composable
internal fun RequestsRow(
    pending: List<MemberRowState>,
    actions: GroupInfoActions,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding)) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MsgrDimens.groupMemberRowHeight)
                .clickable(role = Role.Button) { open = !open }
                .testTag(GroupInfoTags.REQUESTS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                pluralStringResource(R.plurals.group_requests, pending.size, pending.size),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.accent,
            )
        }
        if (open) {
            pending.forEach { member ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = MsgrDimens.groupMemberRowHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val name = Modifier.weight(1f)
                    Text(member.name, style = MsgrTypography.body, color = MsgrColors.text, modifier = name)
                    val target = Modifier.heightIn(min = MinTouchTarget).pressRaised()
                    TextButton(onClick = { actions.onApprove(member.aci) }, modifier = target) {
                        Text(stringResource(R.string.group_request_approve), color = MsgrColors.accent)
                    }
                    TextButton(onClick = { actions.onReject(member.aci) }, modifier = target) {
                        Text(stringResource(R.string.group_request_reject), color = MsgrColors.warn)
                    }
                }
            }
        }
    }
}

/**
 * One member: the 40dp initials tile ("You" for this account), name and role line, the outlined "Admin" badge; an
 * admin's long press on someone else offers "Make admin" and "Remove".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MemberRow(
    member: MemberRowState,
    actions: GroupInfoActions,
    screenshotsAllowed: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding)) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = MsgrDimens.groupMemberRowHeight)
                .combinedClickable(enabled = member.manageable, onLongClick = { menu = true }, onClick = {})
                .semantics(mergeDescendants = true) {}
                .testTag(GroupInfoTags.member(member.aci)),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupRowGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MemberAvatar(member, screenshotsAllowed)
            val lines = Arrangement.spacedBy(MsgrDimens.memberLineGap)
            Column(modifier = Modifier.weight(1f), verticalArrangement = lines) {
                Text(member.name, style = MsgrTypography.bodyStrong, color = MsgrColors.text, maxLines = 1)
                val fallback = if (member.admin) R.string.group_member_role_admin else R.string.group_member_role_member
                val role = member.roleLine ?: stringResource(fallback)
                Text(role, style = MsgrTypography.caption, color = MsgrColors.muted, maxLines = 1)
            }
            if (member.admin) AdminBadge()
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!member.admin) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.group_member_make_admin)) },
                    onClick = {
                        menu = false
                        actions.onMakeAdmin(member.aci)
                    },
                    modifier = Modifier.pressRaised(RectangleShape),
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.group_member_remove), color = MsgrColors.warn) },
                onClick = {
                    menu = false
                    actions.onRemove(member.aci)
                },
                modifier = Modifier.pressRaised(RectangleShape),
            )
        }
    }
}

@Composable
private fun MemberAvatar(
    member: MemberRowState,
    screenshotsAllowed: Boolean,
) {
    // MSGR-33.6-ANDROID: the shared PersonAvatar carries the warning dot for a member whose flag opened to true.
    PersonAvatar(
        size = MsgrDimens.memberAvatarSize,
        screenshotsAllowed = screenshotsAllowed,
        modifier = Modifier.testTag(GroupInfoTags.memberAvatar(member.aci)),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(MsgrDimens.memberAvatarCorner))
                .background(if (member.self) MsgrColors.avatarTile else MsgrColors.memberAvatarTile),
            contentAlignment = Alignment.Center,
        ) {
            val text = if (member.self) stringResource(R.string.group_member_you) else member.initials
            val color = if (member.self) MsgrColors.accent else MsgrColors.memberAvatarText
            Text(text, style = MsgrTypography.initials, color = color)
        }
    }
}

/** The outlined "Admin" pill. */
@Composable
private fun AdminBadge() {
    Box(
        modifier =
        Modifier
            .height(MsgrDimens.adminBadgeHeight)
            .border(MsgrDimens.adminBadgeBorder, MsgrColors.accent, RoundedCornerShape(MsgrDimens.adminBadgeCorner))
            .padding(horizontal = MsgrDimens.adminBadgePadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.group_member_admin), style = MsgrTypography.caption, color = MsgrColors.accent)
    }
}

/** "Leave group": the destructive 48dp button; it asks before the self-removing PATCH. */
@Composable
internal fun LeaveButton(
    title: String,
    onLeave: () -> Unit,
) {
    var confirming by remember { mutableStateOf(false) }
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .height(MsgrDimens.leaveButtonHeight)
            // MSGR-27.2-ANDROID: the fill grows 1dp while held, unclipped.
            .pressFill(SolidColor(MsgrColors.destructiveSurface), RoundedCornerShape(MsgrDimens.leaveButtonCorner))
            .clickable(role = Role.Button) { confirming = true }
            .testTag(GroupInfoTags.LEAVE),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.group_leave), style = MsgrTypography.bodyStrong, color = MsgrColors.warn)
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.group_leave_title, title)) },
            text = { Text(stringResource(R.string.group_leave_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onLeave()
                    },
                    modifier = Modifier.pressRaised().testTag(GroupInfoTags.LEAVE_CONFIRM),
                ) { Text(stringResource(R.string.group_leave_confirm), color = MsgrColors.warn) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }, modifier = Modifier.pressRaised()) {
                    Text(stringResource(R.string.group_cancel))
                }
            },
            containerColor = MsgrColors.surface,
        )
    }
}

/** A surface card with 16dp corners inside the 20dp screen inset. */
@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.groupCardCorner))
            .background(MsgrColors.surface),
    ) { content() }
}

/** The 1dp background-colored rule between a card's rows. */
@Composable
private fun RowRule() {
    HorizontalDivider(thickness = MsgrDimens.groupRowDivider, color = MsgrColors.background)
}

/** A label with its muted value at the end, as one 44dp+ button; a disabled one keeps its value readable. */
// detekt LongParameterList: a row's label, value, height, state, tag, glyph and action, each distinct.
@Suppress("LongParameterList")
@Composable
private fun ValueRow(
    label: String,
    value: String,
    height: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    tag: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = maxOf(height, MinTouchTarget))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = MsgrDimens.groupRowPadding)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = MsgrColors.accent) }
        Text(label, style = MsgrTypography.body, color = MsgrColors.text, modifier = Modifier.weight(1f))
        Text(value, style = MsgrTypography.body, color = MsgrColors.muted)
    }
}

private fun permissionLabel(permission: GroupPermission): Int = when (permission) {
    GroupPermission.EditInfo -> R.string.group_permission_edit_info
    GroupPermission.AddMembers -> R.string.group_permission_add_members
    GroupPermission.SendMessages -> R.string.group_permission_send_messages
    GroupPermission.PinMessages -> R.string.group_permission_pin_messages
}

private fun levelLabel(level: PermissionLevel): Int = when (level) {
    PermissionLevel.Admins -> R.string.group_level_admins
    PermissionLevel.Members -> R.string.group_level_members
}
