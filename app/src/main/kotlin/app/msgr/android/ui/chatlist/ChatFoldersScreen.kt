package app.msgr.android.ui.chatlist

import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/** One user folder as the screen lists it: its name and how many conversations are filed in it. */
@Immutable
data class FolderSummary(
    val name: String,
    val chats: Int,
)

/** Which name sheet is open: creating a folder, or renaming [Rename.from]. */
sealed interface FolderNameMode {
    /** "Create folder". */
    data object Create : FolderNameMode

    /** "Edit <name>": renaming folder [from]. */
    data class Rename(
        val from: String,
    ) : FolderNameMode
}

/** The open name sheet: its [mode] and the [problem] (a string resource) from the last Save, if any. */
@Immutable
data class FolderNameSheetUi(
    val mode: FolderNameMode,
    @StringRes val problem: Int? = null,
)

/**
 * Everything the Chat folders screen renders: [folders] (null until msgr.db answers), the folder whose delete is
 * being confirmed, the name of the folder an undo can still restore, and the open name sheet.
 */
@Immutable
data class ChatFoldersUi(
    val folders: List<FolderSummary>?,
    val confirmDelete: String? = null,
    val undoName: String? = null,
    val nameSheet: FolderNameSheetUi? = null,
)

/** What the screen's controls do; [ChatFoldersRoute] wires them to FolderRepository, settings and navigation. */
interface ChatFoldersActions {
    fun onBack()

    /** "Delete <name>": opens the confirmation sheet; nothing is written yet. */
    fun onAskDelete(name: String)

    /** The sheet's "Delete folder". */
    fun onConfirmDelete()

    /** The sheet's "Cancel" (or a dismiss): closes it, writes nothing. */
    fun onCancelDelete()

    fun onUndo()

    /** "Edit <name>": opens the name sheet to rename it. */
    fun onEdit(name: String)

    /** "Create folder": opens the name sheet for a new folder. */
    fun onCreate()

    fun onNameSubmit(name: String)

    fun onNameDismiss()
}

/**
 * The Chat folders screen (MSGR-3.14-ANDROID) as the Folders artboard draws it: "Back to chats", the title and intro,
 * one card holding the fixed All chats and Unread rows (no actions — they cannot be removed) and a row per user folder
 * with its reorder handle, "Edit <name>" and "Delete <name>", the dashed "Create folder", and — after a delete — the
 * in-screen undo bar. Stateless: [ChatFoldersRoute] supplies [ui] and [actions]. Every control is a 44dp node.
 */
@Composable
fun ChatFoldersScreen(
    ui: ChatFoldersUi,
    actions: ChatFoldersActions,
) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(ChatFoldersTags.SCREEN),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.foldersGap),
    ) {
        FoldersHeader(onBack = actions::onBack)
        val inset = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding)
        Text(
            text = stringResource(R.string.folders_intro),
            style = MsgrTypography.backupsIntro,
            color = MsgrColors.muted,
            modifier = inset,
        )
        FoldersCard(ui.folders.orEmpty(), actions, inset)
        CreateFolderButton(onClick = actions::onCreate, modifier = inset)
        ui.undoName?.let { UndoBar(name = it, onUndo = actions::onUndo, modifier = inset) }
    }
    ui.confirmDelete?.let { name ->
        DeleteFolderSheet(name = name, onConfirm = actions::onConfirmDelete, onCancel = actions::onCancelDelete)
    }
    ui.nameSheet?.let { sheet ->
        FolderNameSheet(sheet = sheet, onSubmit = actions::onNameSubmit, onDismiss = actions::onNameDismiss)
    }
}

@Composable
private fun FoldersHeader(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        IconAction(ChatListIcons.back, stringResource(R.string.folders_back), MsgrColors.text, onBack)
        Text(
            text = stringResource(R.string.folders_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun FoldersCard(
    folders: List<FolderSummary>,
    actions: ChatFoldersActions,
    modifier: Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MsgrDimens.foldersCardCorner))
            .background(MsgrColors.surface),
    ) {
        // The two built-in filters: a separate branch with no action slot, so no Delete/Edit node can exist for them.
        FixedRow(stringResource(R.string.folders_all_chats), stringResource(R.string.folders_all_chats_rule))
        RowRule()
        FixedRow(stringResource(R.string.folders_unread), stringResource(R.string.folders_unread_rule))
        folders.forEach { folder ->
            RowRule()
            FolderRow(folder, actions)
        }
    }
}

@Composable
private fun RowRule() = HorizontalDivider(thickness = MsgrDimens.folderRowDivider, color = MsgrColors.background)

@Composable
private fun FixedRow(
    label: String,
    rule: String,
) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.folderRowHeight)
            .semantics(mergeDescendants = true) {}
            .padding(start = MsgrDimens.fixedRowStartPadding, end = MsgrDimens.fixedRowEndPadding),
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.folderLineGap, Alignment.CenterVertically),
    ) {
        Text(text = label, style = MsgrTypography.bodyStrong, color = MsgrColors.text)
        Text(text = rule, style = MsgrTypography.caption, color = MsgrColors.muted)
    }
}

@Composable
private fun FolderRow(
    folder: FolderSummary,
    actions: ChatFoldersActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.folderRowHeight)
            .padding(start = MsgrDimens.folderRowStartPadding, end = MsgrDimens.folderRowEndPadding)
            .testTag(ChatFoldersTags.row(folder.name)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.folderRowGap),
    ) {
        ReorderHandle(stringResource(R.string.folders_reorder, folder.name))
        Column(
            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.folderLineGap),
        ) {
            Text(
                text = folder.name,
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(R.plurals.folders_chat_count, folder.chats, folder.chats),
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
            )
        }
        IconAction(ChatListIcons.edit, stringResource(R.string.folders_edit, folder.name), MsgrColors.text) {
            actions.onEdit(folder.name)
        }
        IconAction(ChatListIcons.trash, stringResource(R.string.folders_delete, folder.name), MsgrColors.warn) {
            actions.onAskDelete(folder.name)
        }
    }
}

/**
 * The artboard's "Reorder <name>" handle, at the 44dp floor. Drag-to-reorder has no task or criterion in
 * MSGR-3.14-ANDROID, so the handle is drawn and named but offers no action a user could trigger and see do nothing.
 */
@Composable
private fun ReorderHandle(description: String) {
    Box(
        modifier = Modifier.size(MinTouchTarget).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = ChatListIcons.reorder, contentDescription = null, tint = MsgrColors.reorderHandle)
    }
}

/** A 44dp icon button: the glyph centred, [description] its accessible name. */
@Composable
private fun IconAction(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.size(MinTouchTarget).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = tint)
    }
}

/** The dashed accent "Create folder" button, 52dp tall. */
@Composable
private fun CreateFolderButton(
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .height(MsgrDimens.createFolderHeight)
            .clip(RoundedCornerShape(MsgrDimens.createFolderCorner))
            .drawBehind {
                val width = MsgrDimens.createFolderBorder.toPx()
                val dash = MsgrDimens.createFolderDash.toPx()
                drawRoundRect(
                    color = MsgrColors.border,
                    cornerRadius = CornerRadius(MsgrDimens.createFolderCorner.toPx()),
                    style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
                )
            }.clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.createFolderGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = ChatListIcons.plus, contentDescription = null, tint = MsgrColors.accent)
        Text(
            text = stringResource(R.string.folders_create),
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.accent,
        )
    }
}

/** 'Deleted "<name>"' with Undo: a polite live region, like the artboard's role=status bar. */
@Composable
private fun UndoBar(
    name: String,
    onUndo: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .height(MsgrDimens.undoBarHeight)
            .clip(RoundedCornerShape(MsgrDimens.undoBarCorner))
            .background(MsgrColors.surface2)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(ChatFoldersTags.UNDO_BAR)
            .padding(start = MsgrDimens.undoBarStartPadding, end = MsgrDimens.undoBarEndPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.undoBarGap),
    ) {
        Text(
            text = stringResource(R.string.folders_deleted, name),
            style = MsgrTypography.body,
            color = MsgrColors.text,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .widthIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onUndo)
                .padding(horizontal = MsgrDimens.undoButtonPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.folders_undo),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.accent,
            )
        }
    }
}
