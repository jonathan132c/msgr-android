package app.msgr.android.ui.chatlist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.VerifiedBadge
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.android.ui.theme.verifiedBadgeOffset
import app.msgr.android.ui.theme.verifiedBadgeSize
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.TypingLabel

/**
 * One conversation: initials avatar (a note for Note to Self), title with the time — or "Pinned", where the canvas
 * puts it for a pinned row — and the one-line preview with its unread or "@" badge. Long-press opens the row menu.
 *
 * While [typing] is set (MSGR-22.1-ANDROID; already gated by :core's ChatListTyping) the preview text is replaced by
 * the typing preview; the time and the badges stay, and the row's description ends with the typing text — no live
 * region, so the list is not announced on every change.
 *
 * [motionEnabled] is the system's animation setting, read ONCE by the list that composes the rows (ChatListScreen's
 * rememberMotionEnabled, MSGR-11.150-ANDROID) — required, so no row registers its own animator-scale observer.
 */
// combinedClickable: the long-press menu is the ticket's interaction, and foundation still marks it experimental.
// LongParameterList: the row's data, its folder list, formatter, actions, the list's motion setting and two optional
// overlays (photo, typing).
@Suppress("LongParameterList")
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatRow(
    row: ConversationRow,
    folders: List<String>,
    formatter: ChatTimeFormatter,
    actions: ChatRowActions,
    motionEnabled: Boolean,
    locked: Boolean,
    photo: ImageBitmap? = null,
    typing: TypingLabel? = null,
    screenshotsAllowed: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // MSGR-33.9-ANDROID: a locked chat shows "Locked: screenshots allowed" in place of its preview, draft and typing,
    // and its description never names any of them — only what the row still shows (title, time, badge).
    val shownTyping = typing.takeUnless { locked }
    val description =
        if (locked) {
            typingRowDescription(row, formatter, stringResource(R.string.screenshot_chat_locked_preview))
        } else {
            shownTyping?.let { typingRowDescription(row, formatter, typingText(it)) }
        }
    // MSGR-27.2-ANDROID: the row's presses also grow its accent badge.
    val interactions = remember { MutableInteractionSource() }
    Box {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(MsgrDimens.chatRowHeight)
                .testTag(ChatListTags.row(row.id))
                .combinedClickable(
                    interactionSource = interactions,
                    indication = LocalIndication.current,
                    onClick = { actions.open(row) },
                    onLongClick = { menuOpen = true },
                )
                .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
                .padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowGap),
        ) {
            BadgedAvatar(row, photo, screenshotsAllowed)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowLineGap),
            ) {
                TitleLine(row, formatter)
                PreviewLine(row, shownTyping, locked, motionEnabled, interactions)
            }
        }
        RowMenu(row = row, folders = folders, expanded = menuOpen, onClose = { menuOpen = false }, actions = actions)
    }
}

/**
 * The avatar with, for a verified one-to-one peer, the verified badge on its bottom-end corner 5dp outside the edge
 * (MSGR-30.2-ANDROID, Main artboard). The wrapper does not clip, so the badge and its ring overhang the tile; the tile
 * clips itself. :core's derived `verified` is already false for groups and Note to Self — the direct-kind check is a
 * second guard. TalkBack reads "Verified" on the avatar only when the badge shows; the badge itself is decorative.
 *
 * MSGR-33.6-ANDROID: it is the shared [PersonAvatar], so a person whose primary device allows screenshots
 * ([screenshotsAllowed], already gated by :core) also gets the warning dot at its top-left corner.
 */
@Composable
private fun BadgedAvatar(
    row: ConversationRow,
    photo: ImageBitmap?,
    screenshotsAllowed: Boolean,
) {
    val verified = row.verified && row.kind == ConversationKind.Direct
    val description = stringResource(R.string.chat_list_avatar_verified)
    PersonAvatar(
        size = MsgrDimens.avatarSize,
        screenshotsAllowed = screenshotsAllowed,
        modifier =
        Modifier
            .testTag(ChatListTags.avatar(row.id))
            .then(if (verified) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        Avatar(row, photo)
        if (verified) {
            val overhang = MsgrDimens.verifiedBadgeOffset
            VerifiedBadge(
                size = MsgrDimens.verifiedBadgeSize,
                contentDescription = null,
                modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = overhang, y = overhang)
                    .testTag(ChatListTags.verifiedBadge(row.id)),
            )
        }
    }
}

/**
 * The row's tile: the contact's profile picture when one is cached and decoded (MSGR-2.14-ANDROID), else their
 * initials — no key shared yet, no picture, or a file that cannot be read all fall back here, never to an error.
 * The picture is decorative: the title beside it already names the contact for TalkBack.
 */
@Composable
private fun Avatar(
    row: ConversationRow,
    photo: ImageBitmap?,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.avatarSize)
            .clip(RoundedCornerShape(MsgrDimens.avatarCorner))
            .background(MsgrColors.surface2),
        contentAlignment = Alignment.Center,
    ) {
        when {
            row.kind == ConversationKind.Self ->
                Icon(imageVector = ChatListIcons.note, contentDescription = null, tint = MsgrColors.text)
            photo != null ->
                Image(
                    bitmap = photo,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().testTag(ChatListTags.avatarPhoto(row.id)),
                )
            else ->
                Text(
                    text = ChatListFormat.initials(ChatListFormat.displayTitle(row)),
                    style = MsgrTypography.bodyStrong,
                    color = MsgrColors.text,
                    modifier = Modifier.testTag(ChatListTags.avatarInitials(row.id)),
                )
        }
    }
}

@Composable
private fun TitleLine(
    row: ConversationRow,
    formatter: ChatTimeFormatter,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowColumnGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.conversationTitleGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = ChatListFormat.displayTitle(row),
                style = MsgrTypography.rowTitle,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        val trailing =
            when {
                row.pinned -> stringResource(R.string.chat_list_pinned)
                else -> row.lastMessageAt?.let(formatter::format)
            }
        if (trailing != null) {
            Text(
                text = trailing,
                style = MsgrTypography.caption,
                color = if (row.unreadCount > 0 && !row.pinned) MsgrColors.accent else MsgrColors.muted,
                modifier = Modifier.testTag(ChatListTags.time(row.id)),
            )
        }
    }
}

@Composable
private fun PreviewLine(
    row: ConversationRow,
    typing: TypingLabel?,
    locked: Boolean,
    motion: Boolean,
    press: InteractionSource,
) {
    val preview = ChatListFormat.preview(row)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowColumnGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // MSGR-31.19-ANDROID: the newest message still sending (or not sent) is marked before its preview.
        ChatListFormat.statusMark(row)?.takeIf { typing == null && !locked }?.let { StatusMarkIcon(it, row.id) }
        // MSGR-22.1-ANDROID: typing replaces the preview (draft included) until the entry clears, then it returns.
        val swap = Modifier.swapIn(key = typing != null, motionEnabled = motion)
        if (locked) {
            // MSGR-33.9-ANDROID: the preview, the draft and any typing are content this phone may not show.
            Text(
                text = stringResource(R.string.screenshot_chat_locked_preview),
                style = MsgrTypography.body,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag(ChatListTags.LOCKED_PREVIEW),
            )
        } else if (typing != null) {
            TypingPreview(label = typing, motionEnabled = motion, modifier = swap)
        } else {
            Text(
                text = preview.text,
                style = MsgrTypography.body,
                color = if (preview.isDraft) MsgrColors.warn else MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = swap.weight(1f).testTag(ChatListTags.PREVIEW_TEXT),
            )
        }
        // While typing, the row's own description already says the badge, so the badge says nothing of its own.
        val describe = typing == null
        when {
            ChatListFormat.hasMention(row) ->
                Badge(
                    text = stringResource(R.string.chat_list_mention_badge),
                    description = stringResource(R.string.chat_list_mention_badge_description).takeIf { describe },
                    press = press,
                )
            row.unreadCount > 0 -> {
                val count = row.unreadCount
                val description = pluralStringResource(R.plurals.chat_list_unread_badge_description, count, count)
                Badge(
                    text = count.toString(),
                    description = description.takeIf { describe },
                    press = press,
                    modifier = Modifier.testTag(ChatListTags.unreadBadge(row.id)),
                )
            }
        }
    }
}

/**
 * A typing row's description (MSGR-22.1-ANDROID): what the row shows, in order, ending with the typing text —
 * "Mara Okafor, 14:06, 2 unread, typing".
 */
@Composable
private fun typingRowDescription(
    row: ConversationRow,
    formatter: ChatTimeFormatter,
    typing: String,
): String {
    val trailing =
        if (row.pinned) stringResource(R.string.chat_list_pinned) else row.lastMessageAt?.let(formatter::format)
    val unread = row.unreadCount
    val badge =
        when {
            ChatListFormat.hasMention(row) -> stringResource(R.string.chat_list_mention_badge_description)
            unread > 0 -> pluralStringResource(R.plurals.chat_list_typing_unread, unread, unread)
            else -> null
        }
    return listOfNotNull(ChatListFormat.displayTitle(row), trailing, badge, typing).joinToString(", ")
}

/**
 * The accent pill on the preview line: the unread count, or "@" for a mention. TalkBack reads [description] (e.g.
 * "2 unread messages") instead of the bare number or "@"; null (a typing row, MSGR-22.1-ANDROID) reads nothing. The
 * fill grows 1dp with the row's [press] (MSGR-27.2-ANDROID).
 */
@Composable
private fun Badge(
    text: String,
    description: String?,
    press: InteractionSource,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
        modifier
            .clearAndSetSemantics { description?.let { contentDescription = it } }
            .heightIn(min = MsgrDimens.badgeSize)
            .widthIn(min = MsgrDimens.badgeSize)
            .pressFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.badgeCorner), press)
            .padding(horizontal = MsgrDimens.badgeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MsgrTypography.badge, color = MsgrColors.onAccent)
    }
}

/** Pin / Unpin, Mute / Unmute, Mark as read, Move to folder (then the folder list), Delete (local only). */
@Composable
private fun RowMenu(
    row: ConversationRow,
    folders: List<String>,
    expanded: Boolean,
    onClose: () -> Unit,
    actions: ChatRowActions,
) {
    var choosingFolder by remember { mutableStateOf(false) }
    val close = {
        choosingFolder = false
        onClose()
    }
    DropdownMenu(expanded = expanded, onDismissRequest = close) {
        val canDisband by remember(row.id, actions) { actions.canDisband(row) }.collectAsState(initial = false)
        if (choosingFolder) {
            (listOf<String?>(null) + folders).forEach { folder ->
                MenuItem(folder ?: stringResource(R.string.chat_list_no_folder)) {
                    actions.moveToFolder(row, folder)
                    close()
                }
            }
        } else {
            val pin = if (row.pinned) R.string.chat_list_unpin else R.string.chat_list_pin
            MenuItem(stringResource(pin)) {
                actions.setPinned(row, !row.pinned)
                close()
            }
            val mute = if (row.muted) R.string.chat_list_unmute else R.string.chat_list_mute
            MenuItem(stringResource(mute)) {
                actions.setMuted(row, !row.muted)
                close()
            }
            MenuItem(stringResource(R.string.chat_list_mark_read)) {
                actions.markRead(row)
                close()
            }
            MenuItem(stringResource(R.string.chat_list_move_to_folder)) { choosingFolder = true }
            MenuItem(stringResource(R.string.chat_list_delete)) {
                actions.delete(row)
                close()
            }
            if (canDisband) {
                MenuItem(stringResource(R.string.group_disband_confirm)) {
                    actions.disband(row)
                    close()
                }
            }
        }
    }
}

@Composable
private fun MenuItem(
    text: String,
    onClick: () -> Unit,
) {
    // MSGR-27.2-ANDROID: Material's ripple is off, so the menu item takes the raised press.
    DropdownMenuItem(
        text = { Text(text = text, style = MsgrTypography.body) },
        onClick = onClick,
        modifier = Modifier.pressRaised(RectangleShape),
    )
}
