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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.camera.CameraSources
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.neutralFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatListFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.TypingLabel

/**
 * Everything the chat list renders; [rows] is null until msgr.db has answered the first query. [avatars] holds
 * already-decoded profile pictures by peer account (MSGR-2.14-ANDROID; the stateless screen tests' seam — the route
 * decodes per row through ChatListScreen's photo slot instead); a direct row whose peer is absent shows initials.
 * MSGR-3.15-ANDROID: the chip menu's state — [folderMenu] names the folder whose options are open, [confirmDelete]
 * the folder whose delete is being confirmed, [undoName] the deleted folder an Undo can still restore — and each
 * folder's chat count ([folderCounts] null while not read yet: the menu header then shows no count rather than a
 * wrong one; a folder missing from a read map holds no chats).
 */
@Immutable
data class ChatListUi(
    val rows: List<ConversationRow>?,
    val folders: List<String>,
    val filter: ChatFilter,
    val query: String,
    val avatars: Map<String, ImageBitmap> = emptyMap(),
    val folderCounts: Map<String, Int>? = emptyMap(),
    val folderMenu: String? = null,
    val confirmDelete: String? = null,
    val undoName: String? = null,
    /** MSGR-22.1-ANDROID: the rows showing typing now, by row id, already gated (:core ChatListTyping.labels). */
    val typing: Map<String, TypingLabel> = emptyMap(),
    /**
     * MSGR-33.6-ANDROID: the ids of the rows whose person allows screenshots — already gated by :core's
     * ScreenshotWarning (a direct chat whose stored flag opened to true), so a group or Note to Self is never in it.
     */
    val screenshotsAllowed: Set<String> = emptySet(),
    /**
     * MSGR-33.9-ANDROID: the ids of the rows locked on this phone (the chat requires screenshot blocking and
     * screenshots are allowed). Such a row shows "Locked: screenshots allowed" instead of its preview, draft and
     * typing, keeps its title and avatar, and is searched by title only. [ChatListRoute] computes it from msgr.db.
     */
    val locked: Set<String> = emptySet(),
)

/**
 * The folder chip menu's controls (MSGR-3.15-ANDROID); [ChatListRoute] wires them to :core's FolderRepository and
 * navigation. [None] does nothing, for screens and tests that render the chat list without it.
 */
interface FolderMenuActions {
    /** A long press (or TalkBack's "Folder options") on user folder [name]'s chip. */
    fun open(name: String)

    /** The scrim or Back: closes the menu, writes nothing. */
    fun dismiss()

    /** "Edit folder" on folder [name]'s menu: the Chat folders screen. */
    fun edit(name: String)

    /** "Reorder folders": the Chat folders screen. */
    fun reorder()

    /** "Delete folder": the 3.14 confirmation sheet for [name]; nothing is written yet. */
    fun askDelete(name: String)

    fun confirmDelete()

    fun cancelDelete()

    /** The undo bar's Undo, while the repository's window is open. */
    fun undo()

    /** No menu wired: every control does nothing. */
    object None : FolderMenuActions {
        override fun open(name: String) = Unit

        override fun dismiss() = Unit

        override fun edit(name: String) = Unit

        override fun reorder() = Unit

        override fun askDelete(name: String) = Unit

        override fun confirmDelete() = Unit

        override fun cancelDelete() = Unit

        override fun undo() = Unit
    }
}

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

    fun canDisband(row: ConversationRow): kotlinx.coroutines.flow.Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)

    fun disband(row: ConversationRow) = Unit
}

/** What the chat list's controls do; [ChatListRoute] wires them to msgr.db, settings and navigation. */
interface ChatListActions {
    /** The per-row tap and long-press menu actions. */
    val row: ChatRowActions

    fun onQueryChange(query: String)

    fun onFilterSelect(filter: ChatFilter)

    fun onOpenRequests()

    fun onCamera()

    val onPhotos: (() -> Unit)? get() = null

    fun onMoreOptions()

    /** The chip row's "Edit folders" button: opens the Chat folders screen (MSGR-3.14-ANDROID). */
    fun onEditFolders()

    /** A user folder chip's menu (MSGR-3.15-ANDROID). */
    val folderMenu: FolderMenuActions
        get() = FolderMenuActions.None
}

/**
 * The chat list (MSGR-3.5-ANDROID) exactly as the Main artboard draws it: the "Chats" header with Camera and More
 * options, a device-only search, the folder chips, the message-request banner (only when requests exist) and the
 * conversations — pinned first, then most recent. Stateless: [ChatListRoute] supplies [ui] and [actions]. [photo] is
 * a direct row's peer picture, asked only for the rows the list composes (MSGR-2.14-ANDROID): the route decodes there,
 * per visible row; by default it reads [ChatListUi.avatars].
 *
 * MSGR-3.15-ANDROID (FolderMenu artboard): over it, while [ChatListUi.folderMenu] is set, the folder chip's menu
 * (Back closes it); while [ChatListUi.confirmDelete] is set, 3.14's delete sheet; while [ChatListUi.undoName] is set,
 * the undo bar above the "New message" FAB. Chip and row bounds are layout state only, so the menu can hang under
 * the pressed chip wherever the row has scrolled. MSGR-11.53-ANDROID: the bar lies under an open menu's scrim, and the
 * list reserves the bar's measured height (it grows to two lines), not a fixed 52dp.
 */
@Composable
fun ChatListScreen(
    ui: ChatListUi,
    actions: ChatListActions,
    formatter: ChatTimeFormatter,
    photo: @Composable (peerAci: String) -> ImageBitmap? = { ui.avatars[it] },
) {
    val rows = ui.rows
    // MSGR-11.150-ANDROID: the animator scale is one global value — read (and observed) once here for every row.
    val motionEnabled = rememberMotionEnabled()
    val layout = remember { ChipLayout() }
    val menuShown = openMenuFolder(ui) != null
    // The undo bar's measured height (MSGR-11.53-ANDROID): up to two lines, so it can be taller than its 52dp minimum.
    var undoBarPx by remember { mutableIntStateOf(0) }
    val undoBarHeight = with(LocalDensity.current) { undoBarPx.toDp() }.coerceAtLeast(MsgrDimens.undoBarHeight)
    Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { layout.origin = it.positionInRoot() }) {
        // While the folder menu is open it is modal for accessibility too: TalkBack reaches only the card and the
        // "Close folder options" scrim, never the header, search, chips or rows behind them.
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .then(if (menuShown) Modifier.semantics { hideFromAccessibility() } else Modifier),
        ) {
            ChatListHeader(actions)
            SearchField(query = ui.query, onQueryChange = actions::onQueryChange)
            FolderChips(ui, actions, layout)
            if (rows != null) {
                val requests = ChatListFilter.requestCount(rows)
                if (requests > 0) RequestBanner(requests, onClick = actions::onOpenRequests)
                // MSGR-33.9-ANDROID: a locked row is searched by its title only.
                val visible = ChatListFilter.visible(rows, ui.filter, ui.query, ui.locked)
                val hasChats = rows.any { !it.request && !it.blocked }
                if (hasChats) {
                    // The New-message FAB floats over the list's end; this lets the last row's time and badge clear it
                    // (and, while it shows, the undo bar above the FAB, at its measured height).
                    val bottom =
                        if (ui.undoName != null) {
                            MsgrDimens.chatListUndoBottom + undoBarHeight
                        } else {
                            MsgrDimens.fabClearance
                        }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f).testTag(ChatListTags.LIST),
                        contentPadding = PaddingValues(bottom = bottom),
                    ) {
                        items(visible, key = { it.id }) { row ->
                            ChatRow(
                                row = row,
                                folders = ui.folders,
                                formatter = formatter,
                                actions = actions.row,
                                motionEnabled = motionEnabled,
                                locked = row.id in ui.locked,
                                photo = row.peerAci?.let { photo(it) },
                                typing = ui.typing[row.id],
                                screenshotsAllowed = row.id in ui.screenshotsAllowed,
                            )
                        }
                    }
                } else {
                    EmptyState()
                }
            }
        }
        FolderMenuLayer(ui, actions.folderMenu, layout, onUndoBarHeight = { undoBarPx = it })
    }
    ui.confirmDelete?.let { name ->
        val menu = actions.folderMenu
        DeleteFolderSheet(name = name, onConfirm = menu::confirmDelete, onCancel = menu::cancelDelete)
    }
}

/**
 * Where the chip row and each user folder's pill were last laid out, in root coordinates (layout state only). Every
 * chip's bounds go to a plain map, so a scrolling chip row writes no snapshot state; only the chip whose menu is open
 * also publishes its bounds as state, so its open menu follows it when the row moves.
 */
internal class ChipLayout {
    var origin by mutableStateOf(Offset.Zero)
    var row by mutableStateOf<Rect?>(null)
    private val chips = HashMap<String, Rect>()
    private var openChip by mutableStateOf<Rect?>(null)

    fun place(
        name: String,
        bounds: Rect,
        open: Boolean,
    ) {
        chips[name] = bounds
        if (open && openChip != bounds) openChip = bounds
    }

    /** [name]'s last laid-out bounds; read while its menu is open, so a move of that chip recomposes the reader. */
    fun chip(name: String): Rect? = openChip.let { chips[name] }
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
            CameraSources(onCamera = actions::onCamera, onPhotos = actions.onPhotos) { open ->
                HeaderButton(ChatListIcons.camera, stringResource(R.string.chat_list_camera), checkNotNull(open))
            }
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
            // The fill is the button's press surface, grown 1dp while held; no clip, which would hide the growth.
            // MSGR-27.18-ANDROID: the fill is the neutral fade (Main artboard's header buttons).
            .pressFill(neutralFillBrush(), RoundedCornerShape(MsgrDimens.headerButtonCorner))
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

/**
 * All, the user's folders (Work, Family, …), Unread, then the dashed "Edit folders" button (MSGR-3.14-ANDROID). Only a
 * user folder's chip opens the folder menu (MSGR-3.15-ANDROID); All and Unread get no long press and no custom action.
 */
@Composable
private fun FolderChips(
    ui: ChatListUi,
    actions: ChatListActions,
    layout: ChipLayout,
) {
    val chips =
        listOf(ChatFilter.All to stringResource(R.string.chat_list_chip_all)) +
            ui.folders.map { ChatFilter.Folder(it) to it } +
            listOf(ChatFilter.Unread to stringResource(R.string.chat_list_chip_unread))
    val menuOpen = ui.folderMenu.takeIf { ui.confirmDelete == null }
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { layout.row = it.boundsInRoot() }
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
            val folder = (filter as? ChatFilter.Folder)?.name
            FolderChip(
                label = label,
                selected = filter == ui.filter,
                onClick = { actions.onFilterSelect(filter) },
                tag = ChatListTags.chip(filter.key),
                menu =
                folder?.let { name ->
                    ChipMenuHooks(
                        open = name == menuOpen,
                        onLongPress = { actions.folderMenu.open(name) },
                        onPlaced = { bounds -> layout.place(name, bounds, open = name == menuOpen) },
                    )
                },
            )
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
            // MSGR-27.5-ANDROID: the card's fade is its press surface, grown 1dp outside it while held (no clip
            // before it, which cut the growth off).
            .pressFill(neutralFillBrush(), RoundedCornerShape(MsgrDimens.requestRowCorner))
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
