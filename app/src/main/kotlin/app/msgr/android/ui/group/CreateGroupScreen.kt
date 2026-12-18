package app.msgr.android.ui.group

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import app.msgr.android.R
import app.msgr.android.ui.theme.LocalScreenshotFlags
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.core.chatlist.ChatListFormat

/** One person the New group picker offers: an existing direct conversation's peer, by its title. */
data class GroupCandidate(
    val aci: String,
    val name: String,
) {
    override fun toString(): String = "GroupCandidate"
}

/** What the New group screen shows: the candidates, the picked ACIs, the typed name, and whether Create is running. */
data class CreateGroupUi(
    val candidates: List<GroupCandidate>,
    val picked: Set<String>,
    val name: String,
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    /** Create needs a name and at least one member. */
    val canCreate: Boolean get() = name.isNotBlank() && picked.isNotEmpty() && !busy

    override fun toString(): String = "CreateGroupUi(picked=${picked.size}, busy=$busy)"
}

/** The New group screen's events. */
interface CreateGroupActions {
    fun onBack()

    fun onNameChange(name: String)

    fun onToggle(aci: String)

    fun onCreate()
}

/**
 * New group (MSGR-6.2-ANDROID), from the New-message sheet: "Back to chats", the group name field, a member picker over
 * this device's existing direct conversations (initials tile, name, a check), and Create. The Group artboard draws no
 * create screen, so this one is built from its visual language: the same background, 40dp initials tiles and accent.
 */
@Composable
fun CreateGroupScreen(
    ui: CreateGroupUi,
    actions: CreateGroupActions,
) {
    Column(modifier = Modifier.fillMaxSize().background(MsgrColors.background).testTag(CreateGroupTags.ROOT)) {
        CreateGroupHeader(actions::onBack)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.groupScreenGap),
        ) {
            OutlinedTextField(
                value = ui.name,
                onValueChange = actions::onNameChange,
                label = { Text(stringResource(R.string.group_name)) },
                singleLine = true,
                textStyle = MsgrTypography.body,
                modifier = Modifier.fillMaxWidth().testTag(CreateGroupTags.NAME),
            )
            SectionTitle(stringResource(R.string.group_create_members))
        }
        if (ui.candidates.isEmpty()) {
            Text(
                text = stringResource(R.string.group_create_no_chats),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
                modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(ui.candidates, key = { it.aci }) { candidate ->
                CandidateRow(candidate, candidate.aci in ui.picked, actions)
            }
        }
        if (ui.failed) CreateFailed()
        Button(
            onClick = actions::onCreate,
            enabled = ui.canCreate,
            colors = accentButtonColors(),
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(MsgrDimens.screenHorizontalPadding)
                .accentFill(accentFillBrush(), ButtonDefaults.shape, ui.canCreate)
                .heightIn(min = MsgrDimens.leaveButtonHeight)
                .testTag(CreateGroupTags.CREATE),
        ) {
            Text(stringResource(R.string.group_create), style = MsgrTypography.bodyStrong)
        }
    }
}

@Composable
private fun CandidateRow(
    candidate: GroupCandidate,
    picked: Boolean,
    actions: CreateGroupActions,
) {
    // MSGR-27.2-ANDROID: the row's presses also grow its checked box.
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.groupMemberRowHeight)
            .triStateToggleable(
                state = if (picked) ToggleableState.On else ToggleableState.Off,
                interactionSource = interactions,
                indication = LocalIndication.current,
                role = Role.Checkbox,
                onClick = { actions.onToggle(candidate.aci) },
            ).padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(CreateGroupTags.candidate(candidate.aci)),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // MSGR-33.6-ANDROID: the shared PersonAvatar, so a candidate who allows screenshots carries the warning dot.
        PersonAvatar(
            size = MsgrDimens.memberAvatarSize,
            screenshotsAllowed = candidate.aci in LocalScreenshotFlags.current,
        ) {
            Box(
                modifier =
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(MsgrDimens.memberAvatarCorner))
                    .background(MsgrColors.memberAvatarTile),
                contentAlignment = Alignment.Center,
            ) {
                val initials = ChatListFormat.initials(candidate.name)
                Text(initials, style = MsgrTypography.initials, color = MsgrColors.memberAvatarText)
            }
        }
        Text(candidate.name, style = MsgrTypography.bodyStrong, color = MsgrColors.text, modifier = Modifier.weight(1f))
        // Add members' drawn box: a checked box is the accent fade, which Material's Checkbox cannot take.
        CheckBox(checked = picked, press = interactions)
    }
}

/** "Back to chats" and the "New group" heading. */
@Composable
private fun CreateGroupHeader(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.groupHeaderHeight)
            .padding(horizontal = MsgrDimens.groupHeaderPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(MinTouchTarget).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(GroupIcons.back, contentDescription = stringResource(R.string.group_back), tint = MsgrColors.text)
        }
        Text(
            text = stringResource(R.string.group_create_title),
            style = MsgrTypography.title,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** "The group could not be created", above Create. */
@Composable
private fun CreateFailed() {
    Text(
        text = stringResource(R.string.group_create_failed),
        style = MsgrTypography.caption,
        color = MsgrColors.warn,
        modifier =
        Modifier
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .testTag(CreateGroupTags.PROBLEM),
    )
}
