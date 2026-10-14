package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/**
 * The message requests behind the chat list's "N message request" row (MSGR-5.6-ANDROID): every conversation that is
 * still a request and not blocked, most recent first. Opening one shows its messages above Accept / Block / Report.
 */
@Composable
fun MessageRequestsRoute(onOpenConversation: (String) -> Unit) {
    val dao = rememberConversationDao()
    val rows by remember(dao) {
        dao?.conversations?.map { all -> all.filter { it.request && !it.blocked } } ?: emptyFlow()
    }.collectAsState(initial = emptyList())
    MessageRequestsScreen(rows, onOpenConversation)
}

/** The request list: pure, so a test seeds [rows] directly. */
@Composable
fun MessageRequestsScreen(
    rows: List<ConversationRow>,
    onOpenConversation: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().background(MsgrColors.background).testTag(ChatListTags.REQUESTS)) {
        Text(
            text = pluralStringResource(R.plurals.chat_list_requests, rows.size, rows.size),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier =
            Modifier
                .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.sectionTopPadding)
                .semantics { heading() },
        )
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(rows, key = { it.id }) { row ->
                Column(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = MsgrDimens.chatRowHeight)
                        .clickable(role = Role.Button) { onOpenConversation(row.id) }
                        .padding(horizontal = MsgrDimens.screenHorizontalPadding)
                        .testTag(ChatListTags.request(row.id)),
                    verticalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowLineGap, Alignment.CenterVertically),
                ) {
                    Text(
                        text = ChatListFormat.displayTitle(row),
                        style = MsgrTypography.bodyStrong,
                        color = MsgrColors.text,
                    )
                    Text(
                        text = ChatListFormat.preview(row).text,
                        style = MsgrTypography.caption,
                        color = MsgrColors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
