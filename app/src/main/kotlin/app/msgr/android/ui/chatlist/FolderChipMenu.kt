package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The folder options menu (MSGR-3.15-ANDROID, FolderMenu artboard), drawn over the chat list screen: a scrim dimming
 * everything but the chip row ("Close folder options": a tap anywhere outside the card closes it and changes
 * nothing), and the 232dp card 6dp under the pressed chip, kept inside the screen's 20dp sides. The header names the
 * folder and its chat count; "Edit folder" and "Reorder folders" go to the Chat folders screen, like the artboard's
 * links, and the destructive "Delete folder" asks for the 3.14 confirmation. Stateless: the route owns open/closed.
 */
@Composable
internal fun FolderChipMenu(
    anchor: FolderMenuAnchor,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onReorder: () -> Unit,
    onDelete: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val menuWidth = with(density) { MsgrDimens.folderMenuWidth.roundToPx() }
        val inset = with(density) { MsgrDimens.folderMenuEdgeInset.roundToPx() }
        val gap = with(density) { MsgrDimens.folderMenuOffset.roundToPx() }
        val chip = anchor.chip
        val rightmost = max(inset, constraints.maxWidth - menuWidth - inset)
        val x = (chip?.left?.roundToInt() ?: inset).coerceIn(inset, rightmost)
        val chipTop = chip?.top?.roundToInt() ?: 0
        val chipBottom = chip?.bottom?.roundToInt() ?: 0
        val maxHeight = constraints.maxHeight
        // The card's measured height, so a short screen (landscape, split screen) keeps all of it, Delete included.
        var cardHeight by remember { mutableIntStateOf(0) }
        val title = stringResource(R.string.chat_list_folder_menu_title, anchor.name)
        MenuScrim(row = anchor.row, onDismiss = onDismiss)
        Column(
            modifier =
            Modifier
                .offset {
                    val placement = FolderMenuPlacement(chipTop, chipBottom, gap, inset, maxHeight)
                    IntOffset(x, placement.top(cardHeight))
                }.onSizeChanged { cardHeight = it.height }
                .width(MsgrDimens.folderMenuWidth)
                .shadow(MsgrDimens.folderMenuElevation, RoundedCornerShape(MsgrDimens.folderMenuCorner))
                .clip(RoundedCornerShape(MsgrDimens.folderMenuCorner))
                .background(MsgrColors.surface2)
                // A tap on the header or a rule lands on the card, not through it on the dismissing scrim.
                .pointerInput(Unit) { detectTapGestures {} }
                // The artboard's role=menu with aria-label "<name> folder options".
                .semantics { paneTitle = title }
                .testTag(ChatListTags.FOLDER_MENU),
        ) {
            MenuHeader(anchor.name, anchor.chats)
            MenuRule()
            MenuItem(
                icon = ChatListIcons.edit,
                label = stringResource(R.string.chat_list_edit_folder),
                tag = ChatListTags.FOLDER_MENU_EDIT,
                color = MsgrColors.text,
                onClick = onEdit,
            )
            MenuItem(
                icon = ChatListIcons.reorder,
                label = stringResource(R.string.chat_list_reorder_folders),
                tag = ChatListTags.FOLDER_MENU_REORDER,
                color = MsgrColors.text,
                onClick = onReorder,
            )
            MenuRule()
            MenuItem(
                icon = ChatListIcons.trash,
                label = stringResource(R.string.chat_list_delete_folder),
                tag = ChatListTags.FOLDER_MENU_DELETE,
                color = MsgrColors.warn,
                onClick = onDelete,
            )
        }
    }
}

/**
 * The card's vertical place, in pixels of the chat list screen: [gap] under the chip (its [chipBottom]) when the whole
 * card fits above the screen's bottom [inset]; else [gap] above the chip (its [chipTop]) when it fits there; else as
 * low as fits, never above the screen's top [inset] — the card is always kept inside [maxHeight].
 */
internal class FolderMenuPlacement(
    private val chipTop: Int,
    private val chipBottom: Int,
    private val gap: Int,
    private val inset: Int,
    private val maxHeight: Int,
) {
    fun top(height: Int): Int {
        val below = chipBottom + gap
        val above = chipTop - gap - height
        val lowest = maxHeight - inset - height
        return when {
            below <= lowest -> below
            above >= inset -> above
            else -> max(inset, lowest)
        }
    }
}

/** The full-screen dim; the chip row's band is left clear so the pressed chip and its ring read as lifted above it. */
@Composable
private fun MenuScrim(
    row: Rect?,
    onDismiss: () -> Unit,
) {
    val close = stringResource(R.string.chat_list_close_folder_options)
    Box(
        modifier =
        Modifier
            .fillMaxSize()
            .drawBehind {
                if (row == null) {
                    drawRect(MsgrColors.menuScrim)
                } else {
                    drawRect(MsgrColors.menuScrim, size = Size(size.width, row.top))
                    drawRect(
                        MsgrColors.menuScrim,
                        topLeft = Offset(0f, row.bottom),
                        size = Size(size.width, (size.height - row.bottom).coerceAtLeast(0f)),
                    )
                }
            }.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onDismiss,
            ).semantics { contentDescription = close }
            .testTag(ChatListTags.FOLDER_MENU_SCRIM),
    )
}

@Composable
private fun MenuHeader(
    name: String,
    chats: Int?,
) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(
                start = MsgrDimens.folderMenuHeaderHorizontal,
                end = MsgrDimens.folderMenuHeaderHorizontal,
                top = MsgrDimens.folderMenuHeaderTop,
                bottom = MsgrDimens.folderMenuHeaderBottom,
            ),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.folderMenuHeaderGap),
    ) {
        Text(
            text = name,
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // No count until it has been read: an unknown count is left out rather than shown as a wrong one.
        if (chats != null) {
            Text(
                text = pluralStringResource(R.plurals.folders_chat_count, chats, chats),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
            )
        }
    }
}

@Composable
private fun MenuRule() = HorizontalDivider(thickness = MsgrDimens.folderMenuRule, color = MsgrColors.border)

@Composable
private fun MenuItem(
    icon: ImageVector,
    label: String,
    tag: String,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.folderMenuItemHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = MsgrDimens.folderMenuItemPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.folderMenuItemGap),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(MsgrDimens.folderMenuGlyphSize),
        )
        Text(
            text = label,
            style = if (color == MsgrColors.warn) MsgrTypography.bodyStrong else MsgrTypography.body,
            color = color,
        )
    }
}

/**
 * The chat list's undo bar after a delete from the folder menu: 'Deleted "<name>". Chats kept in All.' with Undo, a
 * polite live region like the artboard's role=status bar, lifted by the artboard's `0 8px 24px` shadow. The Folders
 * screen's bar (shared [FolderUndoBar]) with this copy, up to two lines, growing from 52dp rather than fixed at it.
 * Shown while the repository's 5 s window is open.
 */
@Composable
internal fun ChatListUndoBar(
    name: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) = FolderUndoBar(
    text = stringResource(R.string.chat_list_folder_deleted, name),
    tag = ChatListTags.FOLDER_UNDO_BAR,
    onUndo = onUndo,
    modifier =
    modifier
        .shadow(MsgrDimens.chatListUndoElevation, RoundedCornerShape(MsgrDimens.undoBarCorner))
        .heightIn(min = MsgrDimens.undoBarHeight),
    maxLines = 2,
)
