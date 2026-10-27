package app.msgr.android.ui.chatlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import app.msgr.android.ui.theme.MsgrDimens

/**
 * The folder whose menu is drawn: the open one, unless its delete is being confirmed or it is gone. Shared with
 * [ChatListRoute], which tells the shell while it holds (MSGR-11.53-ANDROID), so both agree on "a menu is open".
 */
internal fun openMenuFolder(ui: ChatListUi): String? {
    val open = ui.folderMenu ?: return null
    return open.takeIf { ui.confirmDelete == null && it in ui.folders }
}

/**
 * The undo bar and the open folder menu (relative to the screen); nothing while neither applies. MSGR-11.53-ANDROID:
 * the bar is emitted first, so an open menu's scrim is drawn over it and takes its taps, and while a menu is open the
 * bar is hidden from accessibility like everything else behind the scrim. [onUndoBarHeight] reports the bar's
 * measured height in pixels, which the list reserves (the bar grows to two lines).
 */
@Composable
internal fun BoxScope.FolderMenuLayer(
    ui: ChatListUi,
    menu: FolderMenuActions,
    layout: ChipLayout,
    onUndoBarHeight: (Int) -> Unit,
) {
    val open = openMenuFolder(ui)
    BackHandler(enabled = open != null) { menu.dismiss() }
    ui.undoName?.let { name ->
        ChatListUndoBar(
            name = name,
            onUndo = menu::undo,
            modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = MsgrDimens.chatListUndoInset,
                    end = MsgrDimens.chatListUndoInset,
                    bottom = MsgrDimens.chatListUndoBottom,
                ).onSizeChanged { onUndoBarHeight(it.height) }
                .then(if (open != null) Modifier.semantics { hideFromAccessibility() } else Modifier),
        )
    }
    if (open != null) {
        FolderChipMenu(
            anchor =
            FolderMenuAnchor(
                name = open,
                chats = ui.folderCounts?.let { it[open] ?: 0 },
                chip = layout.chip(open)?.translate(-layout.origin),
                row = layout.row?.translate(-layout.origin),
            ),
            onDismiss = menu::dismiss,
            onEdit = { menu.edit(open) },
            onReorder = menu::reorder,
            onDelete = { menu.askDelete(open) },
        )
    }
}
