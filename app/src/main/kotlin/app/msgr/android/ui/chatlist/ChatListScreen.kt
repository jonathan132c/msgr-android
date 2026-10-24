package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatListFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow

/**
 * Everything the chat list renders; [rows] is null until msgr.db has answered the first query. [avatars] holds
 * already-decoded profile pictures by peer account (MSGR-2.14-ANDROID; the stateless screen tests' seam — the route
 * decodes per row through ChatListScreen's photo slot instead); a direct row whose peer is absent shows initials.
 */
@Immutable
data class ChatListUi(
    val rows: List<ConversationRow>?,
    val folders: List<String>,
    val filter: ChatFilter,
    val query: String,
    val avatars: Map<String, ImageBitmap> = emptyMap(),
)

/** A row's tap and long-press menu actions; every write is local to this device (msgr.db). */
interface ChatRowActions {
    fun open(row: ConversationRow)

    fun setPinned(
        row: ConversationRow,
        pinned: Boolean,
    )

    fun setMuted(
        row: ConversationRow,
        muted: Boolean,
    )

    fun markRead(row: ConversationRow)

    fun moveToFolder(
        row: ConversationRow,
        folder: String?,
    )

    fun delete(row: ConversationRow)
}

/** What the chat list's controls do; [ChatListRoute] wires them to msgr.db, settings and navigation. */
interface ChatListActions {
    /** The per-row tap and long-press menu actions. */
    val row: ChatRowActions

    fun onQueryChange(query: String)

    fun onFilterSelect(filter: ChatFilter)

    fun onOpenRequests()

    fun onCamera()

    fun onMoreOptions()

    /** The chip row's "Edit folders" button: opens the Chat folders screen (MSGR-3.14-ANDROID). */
    fun onEditFolders()
}

/**
 * The chat list (MSGR-3.5-ANDROID) exactly as the Main artboard draws it: the "Chats" header with Camera and More
 * options, a device-only search, the folder chips, the message-request banner (only when requests exist) and the
 * conversations — pinned first, then most recent. Stateless: [ChatListRoute] supplies [ui] and [actions]. [photo] is
 * a direct row's peer picture, asked only for the rows the list composes (MSGR-2.14-ANDROID): the route decodes there,
 * per visible row; by default it reads [ChatListUi.avatars].
 */
@Composable
fun ChatListScreen(
    ui: ChatListUi,
    actions: ChatListActions,
    formatter: ChatTimeFormatter,
    photo: @Composable (peerAci: String) -> ImageBitmap? = { ui.avatars[it] },
) {
    val rows = ui.rows
    Column(modifier = Modifier.fillMaxSize()) {
        ChatListHeader(actions)
        SearchField(query = ui.query, onQueryChange = actions::onQueryChange)
        FolderChips(ui.folders, ui.filter, actions)
        if (rows != null) {
            val requests = ChatListFilter.requestCount(rows)
            if (requests > 0) RequestBanner(requests, onClick = actions::onOpenRequests)
            val visible = ChatListFilter.visible(rows, ui.filter, ui.query)
            val hasChats = rows.any { !it.request && !it.blocked }
            if (hasChats) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f).testTag(ChatListTags.LIST),
                    // The New-message FAB floats over the list's end; this lets the last row's time and badge clear it.
                    contentPadding = PaddingValues(bottom = MsgrDimens.fabClearance),
                ) {
                    items(visible, key = { it.id }) { row ->
                        ChatRow(
                            row = row,
                            folders = ui.folders,
                            formatter = formatter,
                            actions = actions.row,
                            photo = row.peerAci?.let { photo(it) },
                        )
                    }
                }
            } else {
                EmptyState()
            }
        }
    }
}

@Composable
private fun ChatListHeader(actions: ChatListActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.headerHeight)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.chat_list_title),
            style = MsgrTypography.display,
            color = MsgrColors.text,
            // NavShellTest and every shell test find the screen by this heading.
            modifier = Modifier.semantics { heading() },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.headerButtonGap)) {
            HeaderButton(ChatListIcons.camera, stringResource(R.string.chat_list_camera), actions::onCamera)
            val more = stringResource(R.string.chat_list_more_options)
            HeaderButton(ChatListIcons.moreOptions, more, actions::onMoreOptions)
        }
    }
}

@Composable
private fun HeaderButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.headerButtonSize)
            .clip(RoundedCornerShape(MsgrDimens.headerButtonCorner))
            .background(MsgrColors.surface)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = MsgrColors.text)
    }
}

/** Filters the list in memory only — the field has no network path at all ("Search on this device"). */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = MsgrTypography.body.copy(color = MsgrColors.text),
        cursorBrush = SolidColor(MsgrColors.accent),
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = MsgrDimens.sectionTopPadding,
            ).testTag(ChatListTags.SEARCH_FIELD),
        decorationBox = { field ->
            Row(
                modifier =
                Modifier
                    .height(MsgrDimens.searchHeight)
                    .clip(RoundedCornerShape(MsgrDimens.searchCorner))
                    .background(MsgrColors.surface)
                    .padding(horizontal = MsgrDimens.searchInnerPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.searchIconGap),
            ) {
                Icon(imageVector = ChatListIcons.search, contentDescription = null, tint = MsgrColors.muted)
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.chat_list_search_placeholder),
                            style = MsgrTypography.body,
                            color = MsgrColors.muted,
                        )
                    }
                    field()
                }
            }
        },
    )
}

/** All, the user's folders (Work, Family, …), Unread, then the dashed "Edit folders" button (MSGR-3.14-ANDROID). */
@Composable
private fun FolderChips(
    folders: List<String>,
    selected: ChatFilter,
    actions: ChatListActions,
) {
    val chips =
        listOf(ChatFilter.All to stringResource(R.string.chat_list_chip_all)) +
            folders.map { ChatFilter.Folder(it) to it } +
            listOf(ChatFilter.Unread to stringResource(R.string.chat_list_chip_unread))
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(
                start = MsgrDimens.screenHorizontalPadding,
                end = MsgrDimens.screenHorizontalPadding,
                top = ChipRowTopPadding,
                bottom = ChipRowBottomPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { (filter, label) ->
            FolderChip(label = label, selected = filter == selected, onClick = { actions.onFilterSelect(filter) })
        }
        EditFoldersButton(onClick = actions::onEditFolders)
    }
}

/**
 * The message-request banner: shown only while at least one request waits; opens the request list. At least 56dp
 * tall, it grows with the system font scale instead of clipping its subtitle.
 */
@Composable
private fun RequestBanner(
    count: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.requestRowOuterPadding,
                end = MsgrDimens.requestRowOuterPadding,
                bottom = MsgrDimens.requestRowBottomGap,
            ).heightIn(min = MsgrDimens.requestRowHeight)
            .testTag(ChatListTags.REQUEST_BANNER)
            .clip(RoundedCornerShape(MsgrDimens.requestRowCorner))
            .background(MsgrColors.surface)
            .clickable(role = Role.Button, onClick = onClick)
            // The vertical inset keeps grown text off the card's edges; at default scale the 40dp tile + 2 x 8dp
            // is exactly the 56dp minimum, so the default banner is unchanged.
            .padding(horizontal = MsgrDimens.requestRowInnerPadding, vertical = MsgrDimens.requestRowInnerPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatRowGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.requestIconTile)
                .clip(RoundedCornerShape(MsgrDimens.requestIconCorner))
                .background(MsgrColors.border),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = ChatListIcons.person, contentDescription = null, tint = MsgrColors.text)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pluralStringResource(R.plurals.chat_list_requests, count, count),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.text,
            )
            Text(
                text = stringResource(R.string.chat_list_requests_subtitle),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(imageVector = ChatListIcons.chevron, contentDescription = null, tint = MsgrColors.muted)
    }
}

@Composable
private fun EmptyState() {
    Spacer(modifier = Modifier.height(MsgrDimens.emptyStateTopPadding))
    Text(
        text = stringResource(R.string.chat_list_empty),
        style = MsgrTypography.body,
        color = MsgrColors.muted,
        modifier = Modifier.fillMaxWidth().padding(horizontal = MsgrDimens.screenHorizontalPadding),
    )
}
