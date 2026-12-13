package app.msgr.android.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.core.camera.SendTarget
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind

/** What a recipient row draws: its name, the avatar's letters and tile, and the second line. */
private class RowLook(
    val name: String,
    val initials: String,
    val subtitle: String,
    val tile: Color,
    val ink: Color,
)

@Composable
private fun lookOf(
    target: SendTarget,
    enabled: Boolean,
): RowLook = when (target) {
    SendTarget.MyStory -> {
        val name = stringResource(R.string.camera_send_my_story)
        // View once on (enabled false): "Not available for view-once" replaces "Visible for 24 hours" (L94).
        val subtitle =
            stringResource(if (enabled) R.string.camera_send_my_story_sub else R.string.camera_send_my_story_view_once)
        RowLook(
            name,
            ChatListFormat.initials(name),
            subtitle,
            MsgrColors.bannerTileDirect,
            MsgrColors.bannerInkDirect,
        )
    }
    is SendTarget.Chat -> {
        val name = ChatListFormat.displayTitle(target.row)
        val group = target.row.kind == ConversationKind.Group
        val members = target.memberCount
        val subtitle =
            when (target.row.kind) {
                ConversationKind.Group ->
                    if (members == null) {
                        stringResource(R.string.camera_send_sub_group)
                    } else {
                        pluralStringResource(R.plurals.camera_send_sub_group_members, members, members)
                    }
                ConversationKind.Self -> stringResource(R.string.camera_send_sub_note_to_self)
                ConversationKind.Direct -> stringResource(R.string.camera_send_sub_chat)
            }
        RowLook(
            name,
            ChatListFormat.initials(name),
            subtitle,
            if (group) MsgrColors.bannerTileGroup else MsgrColors.bannerTileDirect,
            if (group) MsgrColors.bannerInkGroup else MsgrColors.bannerInkDirect,
        )
    }
    is SendTarget.Contact ->
        RowLook(
            target.name,
            ChatListFormat.initials(target.name),
            stringResource(R.string.camera_send_sub_contact),
            MsgrColors.bannerTileDirect,
            MsgrColors.bannerInkDirect,
        )
}

/**
 * One recipient of the Send to sheet (CameraSend.dc.html's `role="checkbox"` row): a 52dp row with a 38dp avatar tile,
 * the name (15sp, never clamped, so a large font wraps it) over its second line, and the 22dp round box at the end.
 * The WHOLE row is one toggleable checkbox whose merged text is the name and the second line; the box is decorative.
 * [enabled] false (View once, MSGR-31.20-ANDROID: My story) draws it at 45 % and ignores taps.
 */
@Composable
internal fun SendRow(
    target: SendTarget,
    checked: Boolean,
    onToggle: () -> Unit,
    enabled: Boolean = true,
) {
    val look = lookOf(target, enabled)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = CameraSendDimens.rowHeight)
            .alpha(if (enabled) 1f else CameraSendDimens.DISABLED_ALPHA)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .padding(horizontal = CameraSendDimens.rowPadding)
            .testTag(CameraTags.sendRow(target.key)),
        horizontalArrangement = Arrangement.spacedBy(CameraSendDimens.rowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
            Modifier
                .size(CameraSendDimens.avatarSize)
                .background(look.tile, RoundedCornerShape(CameraSendDimens.avatarRadius)),
            contentAlignment = Alignment.Center,
        ) {
            Text(look.initials, style = CameraSendDimens.initialsStyle, color = look.ink, textAlign = TextAlign.Center)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(look.name, style = CameraSendDimens.nameStyle, color = MsgrColors.text)
            Text(look.subtitle, style = CameraSendDimens.subtitleStyle, color = MsgrColors.muted)
        }
        CheckBox(checked)
    }
}

/** The decorative box: a 2dp line-strong ring, or once checked the accent fade with a 12dp tick in onAccent. */
@Composable
private fun CheckBox(checked: Boolean) {
    val base = Modifier.size(CameraSendDimens.checkSize).clearAndSetSemantics { }
    if (checked) {
        Box(base.background(accentFillBrush(), CircleShape), contentAlignment = Alignment.Center) {
            Icon(CameraSendIcons.tick, contentDescription = null, tint = MsgrColors.onAccent)
        }
    } else {
        Box(base.border(CameraSendDimens.checkRing, MsgrColors.bannerHandle, CircleShape))
    }
}
