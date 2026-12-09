package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatarFrame
import app.msgr.core.chatlist.ContactTitles
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupComposerMode
import app.msgr.core.groups.GroupInfoRules
import app.msgr.core.groups.GroupMessageFilters
import app.msgr.core.groups.MemberRowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * A group conversation's extras on the conversation screen (MSGR-6.2-ANDROID): what the composer is ([composer]:
 * open, or replaced by "Only admins can send messages" / "Waiting for an admin to approve"), and the other members the
 * "@" picker offers.
 */
data class GroupConversation(
    val composer: GroupComposerMode,
    val members: List<MemberRowState>,
) {
    override fun toString(): String = "GroupConversation($composer, members=${members.size})"
}

/**
 * The group behind [conversation] when it is a group conversation, re-read after every group write; null for a direct
 * conversation, and while the runtime or the group record loads (until then the screen shows no composer extras).
 */
@Composable
internal fun rememberGroupConversation(
    runtime: MessagingRuntime?,
    conversation: ConversationRow?,
    names: (aci: String) -> String?,
): GroupConversation? {
    val groupId = conversation?.takeIf { it.kind == ConversationKind.Group }?.id
    val record by remember(runtime, groupId) {
        if (runtime != null && groupId != null) runtime.groups.observe(groupId) else emptyFlow()
    }.collectAsState(initial = null)
    val group = record
    val self = runtime?.selfAci
    if (group == null || self == null) return null
    val state = GroupInfoRules.state(group, self, names)
    return GroupConversation(state.composer, state.members.filterNot { it.self })
}

/** Where a group's composer would be when it is not open: the reason, read out when it appears. */
@Composable
internal fun GroupComposerNotice(mode: GroupComposerMode) {
    val text =
        when (mode) {
            GroupComposerMode.AdminsOnly -> R.string.group_composer_admins_only
            GroupComposerMode.PendingApproval -> R.string.group_composer_pending
            GroupComposerMode.Left, GroupComposerMode.Open -> R.string.group_composer_left
        }
    Text(
        text = stringResource(text),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.composerHorizontalPadding,
                top = MsgrDimens.composerTopPadding,
                end = MsgrDimens.composerHorizontalPadding,
                bottom = MsgrDimens.composerBottomPadding,
            ).heightIn(min = MsgrDimens.composerControlSize)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(ConversationTags.GROUP_NOTICE),
    )
}

/**
 * The "@" member picker (MSGR-6.2-ANDROID): while the composer's text ends in `@<query>`, the members whose name starts
 * with the query, one 44dp row each, lazily composed and capped at [MsgrDimens.mentionPickerMaxHeight] (it scrolls
 * past that) so the composer below keeps its height; picking one completes the mention and records whom it names.
 */
@Composable
internal fun MentionPicker(
    composer: ComposerState,
    group: GroupConversation,
    actions: ConversationActions,
) {
    val query = GroupMessageFilters.mentionQuery(composer.text) ?: return
    val matches = group.members.filter { it.name.startsWith(query, ignoreCase = true) }
    if (matches.isEmpty()) return
    val title = stringResource(R.string.group_mention_picker)
    LazyColumn(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .heightIn(max = MsgrDimens.mentionPickerMaxHeight)
            .clip(RoundedCornerShape(MsgrDimens.groupCardCorner))
            .background(MsgrColors.surface)
            .semantics { paneTitle = title }
            .testTag(ConversationTags.MENTION_PICKER),
    ) {
        items(matches, key = { it.aci }) { member ->
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MsgrDimens.groupPermissionRowHeight)
                    .clickable(role = Role.Button) { actions.onMention(member) }
                    .padding(horizontal = MsgrDimens.groupRowPadding),
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.groupRowGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // MSGR-33.6-ANDROID: Android draws no sender avatar on group bubbles, so a group's sender tiles are
                // these member tiles; each takes the warning dot of a member whose flag is true.
                PersonAvatarFrame(
                    member.aci,
                    MsgrDimens.memberAvatarSize,
                    ConversationTags.mentionScreenshotDot(member.aci),
                ) {
                    Box(
                        modifier =
                        Modifier
                            .size(MsgrDimens.memberAvatarSize)
                            .clip(RoundedCornerShape(MsgrDimens.memberAvatarCorner))
                            .background(MsgrColors.memberAvatarTile),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(member.initials, style = MsgrTypography.initials, color = MsgrColors.memberAvatarText)
                    }
                }
                Text(member.name, style = MsgrTypography.bodyStrong, color = MsgrColors.text)
            }
        }
    }
}

/** The picked mentions of [draft] whose `@<name>` is still in [body] (one the user deleted again does not count). */
internal fun GroupConversation?.mentions(
    draft: ComposerState,
    body: String,
): List<String> {
    val members = this?.members.orEmpty()
    return draft.mentions.distinct().filter { aci ->
        val member = members.firstOrNull { it.aci == aci }
        member != null && body.contains("@${member.name}")
    }
}

/** [this] with its trailing `@query` completed to [member]'s name, and [member] recorded as mentioned. */
internal fun ComposerState.withMention(member: MemberRowState): ComposerState {
    val completed = GroupMessageFilters.completeMention(text, member.name)
    return copy(text = completed, mentions = mentions + member.aci)
}

/** Sends [body] to group [groupId] on this scope, off the main thread, under the protocol lock (GroupRuntime). */
internal fun CoroutineScope.sendToGroup(
    runtime: MessagingRuntime,
    groupId: String,
    body: String,
    mentions: List<String>,
) {
    launch { Messaging.guarded("group_send_failed") { runtime.groups.send(groupId, body, mentions) } }
}

/**
 * [row] is on screen with unread messages: a direct chat is marked displayed (read receipts as allowed); a group sends
 * no read receipts (MSGR-6.2-ANDROID), but its messages are still read, so each timed one starts its countdown.
 */
internal suspend fun markOnScreen(
    runtime: MessagingRuntime,
    row: ConversationRow,
) {
    if (row.kind == ConversationKind.Group) {
        Messaging.guarded("group_mark_read_failed") { runtime.markGroupDisplayed(row) }
    } else {
        Messaging.guarded("mark_displayed_failed") { runtime.markDisplayed(row) }
    }
}

/** Contact titles by ACI, from this device's direct conversations (the names the "@" picker and Group info show). */
@Composable
internal fun rememberContactTitles(): Map<String, String> {
    val dao = rememberConversationDao()
    val rows by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    // MSGR-11.150-ANDROID: :core's one mapping, shared with the chat list's group typing copy.
    return remember(rows) { ContactTitles.of(rows.orEmpty()) }
}
