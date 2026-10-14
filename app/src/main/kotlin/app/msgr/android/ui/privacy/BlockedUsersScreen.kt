package app.msgr.android.ui.privacy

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.RequestActionResult
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Settings → Privacy → Blocked users (MSGR-5.6-ANDROID): every blocked conversation, read live from msgr.db, each
 * with Unblock — DELETE /accounts/blocks/{aci}, then the conversation shows again. A failed unblock changes nothing
 * and says so.
 */
@Composable
fun BlockedUsersRoute(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("blocked_runtime_failed") { Messaging.get(context) }
    }
    val dao = rememberConversationDao()
    val rows by remember(dao) { dao?.conversations?.map { all -> all.filter { it.blocked } } ?: emptyFlow() }
        .collectAsState(initial = null)
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BlockedUsersScreen(
        rows = rows,
        notice = if (failed) stringResource(R.string.request_action_failed) else null,
        onBack = onBack,
        onUnblock = { row ->
            val peer = row.peerAci
            val ready = runtime
            if (peer != null && ready != null) {
                failed = false
                scope.launch {
                    val result = Messaging.guarded("unblock_failed") { ready.actions.unblock(peer) }
                    failed = result !is RequestActionResult.Done
                }
            }
        },
    )
}

/** The Blocked users list: pure, so an instrumented test seeds [rows] directly ([rows] null while loading). */
@Composable
fun BlockedUsersScreen(
    rows: List<ConversationRow>?,
    notice: String?,
    onBack: () -> Unit,
    onUnblock: (ConversationRow) -> Unit,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .testTag(PrivacyTags.BLOCKED_ROOT),
    ) {
        BlockedHeader(onBack)
        notice?.let {
            Text(
                text = it,
                style = MsgrTypography.caption,
                color = MsgrColors.warn,
                modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            )
        }
        when {
            rows == null -> Unit
            rows.isEmpty() ->
                Text(
                    text = stringResource(R.string.blocked_empty),
                    style = MsgrTypography.body,
                    color = MsgrColors.muted,
                    modifier =
                    Modifier
                        .padding(horizontal = MsgrDimens.screenHorizontalPadding)
                        .testTag(PrivacyTags.BLOCKED_EMPTY),
                )
            else ->
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(rows, key = { it.id }) { row -> BlockedRow(row, onUnblock) }
                }
        }
    }
}

@Composable
private fun BlockedHeader(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.backButtonSize)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(PrivacyTags.BLOCKED_BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.blocked_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.privacy_blocked_users),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** One blocked account: its title and an Unblock button. */
@Composable
private fun BlockedRow(
    row: ConversationRow,
    onUnblock: (ConversationRow) -> Unit,
) {
    val title = ChatListFormat.displayTitle(row)
    val label = stringResource(R.string.blocked_unblock_named, title)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Text(
            text = title,
            style = MsgrTypography.body,
            color = MsgrColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(onClickLabel = label, role = Role.Button) { onUnblock(row) }
                .padding(horizontal = MsgrDimens.rowValueGap)
                .testTag(PrivacyTags.blockedUnblock(row.id)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.blocked_unblock),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.accent,
            )
        }
    }
}
