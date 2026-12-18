// detekt TooManyFunctions: one composable per artboard block and row kind, private to the one screen.
@file:Suppress("TooManyFunctions")

package app.msgr.android.ui.contact

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.VerifiedBadge
import app.msgr.android.ui.theme.contactActionCorner
import app.msgr.android.ui.theme.contactActionGap
import app.msgr.android.ui.theme.contactActionHeight
import app.msgr.android.ui.theme.contactActionInnerGap
import app.msgr.android.ui.theme.contactActionsTop
import app.msgr.android.ui.theme.contactAvatarCorner
import app.msgr.android.ui.theme.contactAvatarSize
import app.msgr.android.ui.theme.contactBlockCorner
import app.msgr.android.ui.theme.contactBlockHeight
import app.msgr.android.ui.theme.contactBottomPadding
import app.msgr.android.ui.theme.contactCardCorner
import app.msgr.android.ui.theme.contactHeaderHeight
import app.msgr.android.ui.theme.contactHeaderPadding
import app.msgr.android.ui.theme.contactIdentityGap
import app.msgr.android.ui.theme.contactProfileRowMinHeight
import app.msgr.android.ui.theme.contactRowDivider
import app.msgr.android.ui.theme.contactRowGap
import app.msgr.android.ui.theme.contactRowPadding
import app.msgr.android.ui.theme.contactSectionGap
import app.msgr.android.ui.theme.contactTitleGap
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.nicknameRowLineGap
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.android.ui.theme.verifiedBadgeSizeFor
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.profile.ContactTitle

/**
 * The contact profile of a direct conversation's peer (MSGR-18.1-ANDROID), the Contact info artboard top to bottom:
 * back; the large rounded-square avatar (picture, else initials on the accent-dim tile); the name with the accent
 * verified check (and, while a nickname and identity name are known, "Nickname · profile name …" under it); Message /
 * Voice / Video; a card of the Nickname row (always first, opening [NicknameSheet]), Profile name and Username (each
 * hidden when unknown); a card of Disappearing messages, Verify safety number and Mute notifications; and the
 * destructive Block / Unblock button, Block behind a confirmation dialog. Every row and button is one semantics node
 * at least [MsgrDimens.contactProfileRowMinHeight] tall. Stateless but for the dialog and the sheet.
 */
@Composable
fun ContactProfileScreen(
    state: ContactProfileUiState,
    actions: ContactProfileActions,
    modifier: Modifier = Modifier,
) {
    val firstName = ContactTitle.firstName(state.title)
    var editingNickname by remember { mutableStateOf(false) }
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = MsgrDimens.contactBottomPadding)
            .testTag(ContactProfileTags.ROOT),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.contactSectionGap),
    ) {
        Header(actions::onBack)
        Identity(state)
        ActionButtons(state, firstName, actions)
        DetailsCard(state) { editingNickname = true }
        SettingsCard(state, actions)
        BlockButton(state.blocked, firstName, actions)
        state.notice?.let { Notice(it) }
    }
    if (editingNickname) {
        NicknameSheet(
            current = state.nickname,
            nicknamedName = state.nicknamedName,
            previewTitle = state.nicknamePreviewTitle,
            onSave = { text ->
                editingNickname = false
                actions.onSaveNickname(text)
            },
            onRemove = {
                editingNickname = false
                actions.onRemoveNickname()
            },
            onDismiss = { editingNickname = false },
        )
    }
}

/** Back, where the profile and its not-ready states ([ContactProfileStatus]) both have it. */
@Composable
internal fun Header(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.contactHeaderHeight)
            .padding(horizontal = MsgrDimens.contactHeaderPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.contactProfileRowMinHeight)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(ContactProfileTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ContactIcons.back, contentDescription = stringResource(R.string.contact_back), tint = MsgrColors.text)
        }
    }
}

/**
 * The large avatar (picture, else initials), through the shared PersonAvatar (MSGR-33.6-ANDROID): its warning dot is a
 * sibling of the tile, outside the cleared initials subtree, so it is announced even though the tile is decorative.
 */
@Composable
private fun IdentityAvatar(state: ContactProfileUiState) {
    PersonAvatar(
        size = MsgrDimens.contactAvatarSize,
        screenshotsAllowed = state.screenshotsAllowed,
        modifier = Modifier.testTag(ContactProfileTags.AVATAR),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(MsgrDimens.contactAvatarCorner))
                .background(MsgrColors.avatarTile),
            contentAlignment = Alignment.Center,
        ) {
            val photo = state.avatar
            if (photo != null) {
                // Decorative: the name under it is the heading TalkBack reads.
                Image(
                    bitmap = photo,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Decorative like the picture (MSGR-11.90-ANDROID): TalkBack goes from Back straight to the name.
                Text(
                    text = ChatListFormat.initials(state.title),
                    style = MsgrTypography.callInitials,
                    color = MsgrColors.accent,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

/** The large avatar, then the name (a heading) with the verified check when the safety number is marked verified. */
@Composable
private fun Identity(state: ContactProfileUiState) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.screenHorizontalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.contactIdentityGap),
    ) {
        IdentityAvatar(state)
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactTitleGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.title,
                style = MsgrTypography.screenTitle,
                color = MsgrColors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() }.testTag(ContactProfileTags.TITLE),
            )
            if (state.verified) {
                // MSGR-30.2-ANDROID: the shared badge, sized to the name's line height (tag kept from MSGR-18.1).
                VerifiedBadge(
                    size = verifiedBadgeSizeFor(MsgrTypography.screenTitle),
                    contentDescription = stringResource(R.string.contact_verified),
                    modifier = Modifier.testTag(ContactProfileTags.VERIFIED_CHECK),
                )
            }
        }
        NicknameSubtitle(state)
    }
}

/** While a nickname is the title, name the known identity it replaces (MSGR-11.91-ANDROID: no display fallback). */
@Composable
private fun NicknameSubtitle(state: ContactProfileUiState) {
    if (state.nickname == null || state.nicknamedName.isNullOrBlank()) return
    Text(
        text = stringResource(R.string.nickname_subtitle, state.nicknamedName),
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(ContactProfileTags.NICKNAME_SUBTITLE),
    )
}

/** Message, Voice and Video: three equal buttons; Voice and Video disabled while calls are not allowed. */
@Composable
private fun ActionButtons(
    state: ContactProfileUiState,
    firstName: String,
    actions: ContactProfileActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .padding(top = MsgrDimens.contactActionsTop),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactActionGap),
    ) {
        val each = Modifier.weight(1f)
        ActionButton(
            ActionSpec(
                ContactIcons.message,
                stringResource(R.string.contact_message),
                stringResource(R.string.contact_message_description, firstName),
                ContactProfileTags.MESSAGE,
            ),
            enabled = true,
            modifier = each,
            onClick = actions::onMessage,
        )
        ActionButton(
            ActionSpec(
                ContactIcons.phone,
                stringResource(R.string.contact_voice),
                stringResource(R.string.contact_voice_description, firstName),
                ContactProfileTags.VOICE,
            ),
            enabled = state.callsEnabled,
            modifier = each,
        ) { actions.onStartCall(video = false) }
        ActionButton(
            ActionSpec(
                ContactIcons.video,
                stringResource(R.string.contact_video),
                stringResource(R.string.contact_video_description, firstName),
                ContactProfileTags.VIDEO,
            ),
            enabled = state.callsEnabled,
            modifier = each,
        ) { actions.onStartCall(video = true) }
    }
}

/** One action button's glyph, visible label, accessibility label and test id. */
private class ActionSpec(
    val icon: ImageVector,
    val label: String,
    val description: String,
    val tag: String,
)

@Composable
private fun ActionButton(
    spec: ActionSpec,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    // Alpha BEFORE the fill (MSGR-11.90-ANDROID, as BackupsButtons since MSGR-11.30): a graphics layer only affects
    // what is drawn after it in the chain, so the other order dimmed the glyph and label but left the surface fill at
    // full strength — disabled, yet looking tappable. MSGR-27.18-ANDROID: the call shortcuts are tappable cards, so an
    // enabled one is the neutral fade, a press surface grown 1dp while held (no clip before it, which would hide the
    // growth); a disabled one stays the flat surface and never grows.
    Column(
        modifier =
        modifier
            .heightIn(min = MsgrDimens.contactActionHeight)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA)
            .pressFill(
                if (enabled) neutralFillBrush() else SolidColor(MsgrColors.surface),
                RoundedCornerShape(MsgrDimens.contactActionCorner),
                enabled = enabled,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = spec.description }
            .testTag(spec.tag),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.contactActionInnerGap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(spec.icon, contentDescription = null, tint = MsgrColors.accent)
        Text(spec.label, style = MsgrTypography.caption, color = MsgrColors.text)
    }
}

/**
 * The first card: the Nickname row first (MSGR-18.4-ANDROID, always), then Profile name (the decrypted name) and
 * Username (mono), each only when known.
 */
@Composable
private fun DetailsCard(
    state: ContactProfileUiState,
    onEditNickname: () -> Unit,
) {
    val name = state.profileName?.takeIf { it.isNotBlank() }
    val username = state.username?.takeIf { it.isNotBlank() }
    Card {
        NicknameRow(state.nickname, onEditNickname)
        if (name != null || username != null) RowRule()
        if (name != null) {
            val label = stringResource(R.string.contact_profile_name)
            InfoRow(label, name, MsgrTypography.body, ContactProfileTags.PROFILE_NAME)
        }
        if (name != null && username != null) RowRule()
        if (username != null) {
            val label = stringResource(R.string.contact_username)
            InfoRow(label, username, MsgrTypography.mono, ContactProfileTags.USERNAME)
        }
    }
}

/** Disappearing messages, Verify safety number and Mute notifications. */
@Composable
private fun SettingsCard(
    state: ContactProfileUiState,
    actions: ContactProfileActions,
) {
    Card {
        val timer =
            if (state.timerSeconds > 0) {
                ConversationFormat.timerLabel(state.timerSeconds)
            } else {
                stringResource(R.string.contact_off)
            }
        LinkRow(
            label = stringResource(R.string.contact_disappearing),
            value = timer,
            valueColor = MsgrColors.muted,
            tag = ContactProfileTags.TIMER,
            onClick = actions::onOpenTimer,
        )
        // MSGR-33.9-ANDROID: below "Disappearing messages", above Verify.
        RowRule()
        ScreenshotRequirementRow(state.screenshotsRequired, actions::onToggleScreenshots)
        RowRule()
        LinkRow(
            label = stringResource(R.string.safety_number_open),
            value = stringResource(if (state.verified) R.string.contact_verified else R.string.contact_not_verified),
            valueColor = if (state.verified) MsgrColors.accent else MsgrColors.muted,
            tag = ContactProfileTags.VERIFY,
            onClick = actions::onOpenVerify,
        )
        RowRule()
        MuteRow(state.muted, actions::onToggleMute)
    }
}

/**
 * MSGR-18.4-ANDROID: the pencil, "Nickname: <nickname>" (or "Add nickname") over "Only you see this", and a chevron —
 * one button opening the nickname sheet.
 */
@Composable
private fun NicknameRow(
    nickname: String?,
    onClick: () -> Unit,
) {
    val line =
        if (nickname != null) stringResource(R.string.nickname_row, nickname) else stringResource(R.string.nickname_add)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
            .clickable(onClickLabel = line, role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.contactRowPadding)
            .testTag(ContactProfileTags.NICKNAME),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ContactIcons.pencil, contentDescription = null, tint = MsgrColors.accent)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.nicknameRowLineGap),
        ) {
            Text(
                text = line,
                style = MsgrTypography.body,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(R.string.nickname_only_you), style = MsgrTypography.caption, color = MsgrColors.muted)
        }
        Icon(ContactIcons.chevron, contentDescription = null, tint = MsgrColors.muted)
    }
}

/** A label and its value, one merged node, not tappable. */
@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueStyle: TextStyle,
    tag: String,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = MsgrDimens.contactRowPadding)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MsgrTypography.body, color = MsgrColors.text)
        Text(
            text = value,
            style = valueStyle,
            color = MsgrColors.muted,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** A label, its value and a chevron, as one button opening another screen. */
@Composable
private fun LinkRow(
    label: String,
    value: String,
    valueColor: Color,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.contactRowPadding)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MsgrTypography.body, color = MsgrColors.text, modifier = Modifier.weight(1f))
        Text(value, style = MsgrTypography.body, color = valueColor)
        Icon(ContactIcons.chevron, contentDescription = null, tint = MsgrColors.muted)
    }
}

/** "Mute notifications" with its "On" / "Off" value: the whole row is the toggle (Role.Switch). */
@Composable
private fun MuteRow(
    muted: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.contactProfileRowMinHeight)
            .toggleable(value = muted, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = MsgrDimens.contactRowPadding)
            .testTag(ContactProfileTags.MUTE),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.contactRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.contact_mute),
            style = MsgrTypography.body,
            color = MsgrColors.text,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(if (muted) R.string.contact_on else R.string.contact_off),
            style = MsgrTypography.body,
            color = if (muted) MsgrColors.accent else MsgrColors.muted,
        )
    }
}

/** "Block <first name>" (asks first) or, when blocked, "Unblock <first name>": the full-width destructive button. */
@Composable
private fun BlockButton(
    blocked: Boolean,
    firstName: String,
    actions: ContactProfileActions,
) {
    var confirming by remember { mutableStateOf(false) }
    val label = stringResource(if (blocked) R.string.contact_unblock else R.string.contact_block, firstName)
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .heightIn(min = maxOf(MsgrDimens.contactBlockHeight, MsgrDimens.contactProfileRowMinHeight))
            .clip(RoundedCornerShape(MsgrDimens.contactBlockCorner))
            .background(MsgrColors.destructiveSurface)
            .clickable(role = Role.Button) { if (blocked) actions.onUnblock() else confirming = true }
            .testTag(ContactProfileTags.BLOCK),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MsgrTypography.bodyStrong, color = MsgrColors.warn)
    }
    if (confirming) {
        BlockDialog(firstName, onDismiss = { confirming = false }) {
            confirming = false
            actions.onBlock()
        }
    }
}

@Composable
private fun BlockDialog(
    firstName: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val buttonHeight = Modifier.heightIn(min = MsgrDimens.contactProfileRowMinHeight)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.contact_block_title, firstName)) },
        text = { Text(stringResource(R.string.contact_block_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = buttonHeight.pressRaised().testTag(ContactProfileTags.BLOCK_CONFIRM),
            ) {
                Text(stringResource(R.string.contact_block_confirm), color = MsgrColors.warn)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = buttonHeight.pressRaised().testTag(ContactProfileTags.BLOCK_CANCEL),
            ) {
                Text(stringResource(R.string.contact_cancel))
            }
        },
        containerColor = MsgrColors.surface,
    )
}

@Composable
private fun Notice(text: String) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(ContactProfileTags.NOTICE),
    )
}

/** A surface card with rounded corners inside the screen inset. */
@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.contactCardCorner))
            .background(MsgrColors.surface),
    ) { content() }
}

/** The 1dp background-colored rule between a card's rows. */
@Composable
private fun RowRule() {
    HorizontalDivider(thickness = MsgrDimens.contactRowDivider, color = MsgrColors.background)
}
