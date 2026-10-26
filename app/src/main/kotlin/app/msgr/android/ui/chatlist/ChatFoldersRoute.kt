package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlFolderStore
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.FolderNameResult
import app.msgr.core.chatlist.FolderRepository
import app.msgr.core.chatlist.PendingUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Chat folders screen (MSGR-3.14-ANDROID) over msgr.db: the folder list and counts from ConversationDao's Flows,
 * every write through :core's [FolderRepository] over [SqlFolderStore] on the single writer. A confirmed delete that
 * removes the selected chip moves the persisted selection to All; a rename moves it to the new name. Undo is offered
 * while the repository says the window is open — the bar hides on that signal, and leaving the screen closes the
 * window. Nothing here makes a network call.
 */
@Composable
fun ChatFoldersRoute(
    onBack: () -> Unit,
    clock: () -> Long = { FolderUndoClock.now() },
) {
    val context = LocalContext.current.applicationContext
    val dao = rememberConversationDao()
    val names by remember(dao) { dao?.folders ?: emptyFlow() }.collectAsState(initial = null)
    val counts by remember(dao) { dao?.folderCounts ?: emptyFlow() }.collectAsState(initial = emptyMap())
    val repository = remember(dao) { dao?.let { FolderRepository(SqlFolderStore(it), clock) } }
    val back by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    val controller = remember(repository) { FoldersController(context, repository, scope) { back() } }

    // Leaving the screen ends the window simply by dropping this repository; no commit() on dispose, so an Undo
    // tapped just before Back still reaches the store.
    controller.undo?.let { pending ->
        LaunchedEffect(pending) {
            while (repository?.canUndo(pending) == true) {
                delay((pending.deadline - clock()).coerceIn(1L, UNDO_POLL_MS))
            }
            controller.expired(pending)
        }
    }
    ChatFoldersScreen(
        ui =
        ChatFoldersUi(
            folders = names?.map { FolderSummary(it, counts[it] ?: 0) },
            confirmDelete = controller.confirming,
            undoName = controller.undo?.deleted?.name,
            nameSheet = controller.nameSheet,
        ),
        actions = controller,
    )
}

/** The screen's transient state and its writes, so the composable above stays the wiring only. */
private class FoldersController(
    private val context: Context,
    private val repository: FolderRepository?,
    private val scope: CoroutineScope,
    private val back: () -> Unit,
) : ChatFoldersActions {
    var confirming by mutableStateOf<String?>(null)
        private set
    var undo by mutableStateOf<PendingUndo?>(null)
        private set
    var nameSheet by mutableStateOf<FolderNameSheetUi?>(null)
        private set

    /** [pending]'s window closed on its own (the repository's signal): stop offering Undo. */
    fun expired(pending: PendingUndo) {
        if (undo === pending) undo = null
    }

    override fun onBack() = back()

    override fun onAskDelete(name: String) {
        confirming = name
    }

    override fun onConfirmDelete() {
        val name = confirming
        confirming = null
        val repo = repository
        if (name == null || repo == null) return
        // Started at once, and the delete with its chip fallback is not cancellable: leaving the screen mid-delete must
        // not leave a deleted folder still persisted as the selected chip.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val pending =
                withContext(NonCancellable) {
                    withContext(MsgrDb.dispatcher) { repo.delete(name) }?.also {
                        // Persisted before the bar shows, so whatever reads settings next already sees All.
                        moveSelectedChip(context, from = name, to = null)
                    }
                }
            if (pending != null) undo = pending
        }
    }

    override fun onCancelDelete() {
        confirming = null
    }

    override fun onUndo() {
        val pending = undo
        val repo = repository
        if (pending == null || repo == null) return
        undo = null
        // Started at once and not cancellable: an Undo tapped just before Back still restores the folder.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + MsgrDb.dispatcher) { repo.undo(pending) }
        }
    }

    override fun onEdit(name: String) {
        nameSheet = FolderNameSheetUi(FolderNameMode.Rename(name))
    }

    override fun onCreate() {
        nameSheet = FolderNameSheetUi(FolderNameMode.Create)
    }

    override fun onNameSubmit(name: String) {
        val sheet = nameSheet
        val repo = repository
        if (sheet == null || repo == null) return
        scope.launch {
            val mode = sheet.mode
            val result =
                withContext(MsgrDb.dispatcher) {
                    when (mode) {
                        FolderNameMode.Create -> repo.create(name)
                        is FolderNameMode.Rename -> repo.rename(mode.from, name)
                    }
                }
            if (result is FolderNameResult.Saved && mode is FolderNameMode.Rename) {
                moveSelectedChip(context, from = mode.from, to = result.name)
            }
            nameSheet =
                when (result) {
                    is FolderNameResult.Saved, FolderNameResult.Missing -> null
                    FolderNameResult.Blank -> sheet.copy(problem = R.string.folders_name_blank)
                    FolderNameResult.Taken -> sheet.copy(problem = R.string.folders_name_taken)
                }
        }
    }

    override fun onNameDismiss() {
        nameSheet = null
    }
}

/**
 * Keeps the persisted chat-list chip pointing at a folder that exists: when it is folder [from], it becomes folder
 * [to], or All when [to] is null (the folder was deleted). Any other selection is left alone. Shared with the chat
 * list's folder menu (MSGR-3.15-ANDROID), whose delete applies the same fallback.
 */
internal suspend fun moveSelectedChip(
    context: Context,
    from: String,
    to: String?,
) {
    val settings = openSettings(context)
    if (settings != null && settings.selectedFolderChip() == ChatFilter.Folder(from).key) {
        settings.setSelectedFolderChip(if (to == null) ChatFilter.All.key else ChatFilter.Folder(to).key)
    }
}

/**
 * How often, at most, an undo bar re-asks the repository whether its window is still open (this screen's and, since
 * MSGR-3.15-ANDROID, the chat list's).
 */
internal const val UNDO_POLL_MS = 250L
