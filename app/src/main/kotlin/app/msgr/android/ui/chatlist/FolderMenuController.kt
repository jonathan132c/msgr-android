package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlFolderStore
import app.msgr.core.chatlist.FolderRepository
import app.msgr.core.chatlist.PendingUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The chat list's folder chip menu (MSGR-3.15-ANDROID) over msgr.db: :core's [FolderRepository] over [SqlFolderStore]
 * on the single writer — the same rules, sheet and selected-chip fallback as the Chat folders screen (MSGR-3.14), with
 * this route's own 5 s undo window on [FolderUndoClock]. The bar hides on the repository's "window closed" answer;
 * leaving the chat list ends the window by dropping the repository. "Edit folder" / "Reorder folders" call
 * [onEditFolders] (the Chat folders screen). Nothing here makes a network call.
 */
@Composable
internal fun rememberFolderMenuController(
    dao: ConversationDao?,
    onEditFolders: () -> Unit,
): FolderMenuController {
    val context = LocalContext.current.applicationContext
    val clock: () -> Long = { FolderUndoClock.now() }
    val repository = remember(dao) { dao?.let { FolderRepository(SqlFolderStore(it), clock) } }
    val scope = rememberCoroutineScope()
    val navigate by rememberUpdatedState(onEditFolders)
    val controller = remember(repository) { FolderMenuController(context, repository, scope) { navigate() } }
    controller.pending?.let { pending ->
        LaunchedEffect(pending) {
            while (repository?.canUndo(pending) == true) {
                delay((pending.deadline - clock()).coerceIn(1L, UNDO_POLL_MS))
            }
            controller.expired(pending)
        }
    }
    return controller
}

/** What the open folder menu shows and where: the folder, its chat count, and the laid-out chip it hangs from. */
internal data class FolderMenuAnchor(
    val name: String,
    /** The folder's chat count; null until it has been read, when the header shows no count. */
    val chats: Int?,
    /** The pressed chip's drawn pill, relative to the chat list screen (null until it has been laid out). */
    val chip: Rect?,
    /** The chip row, relative to the screen: drawn above the scrim, as the artboard's z-index puts it. */
    val row: Rect?,
)

/** The menu's transient state — open menu, delete being confirmed, undo on offer — and its writes. */
internal class FolderMenuController(
    private val context: Context,
    private val repository: FolderRepository?,
    private val scope: CoroutineScope,
    private val navigate: () -> Unit,
) : FolderMenuActions {
    /** The folder whose menu is open. */
    var menuFor by mutableStateOf<String?>(null)
        private set

    /** The folder whose delete the sheet is confirming. */
    var confirming by mutableStateOf<String?>(null)
        private set

    /** The delete an Undo can still reverse. */
    var pending by mutableStateOf<PendingUndo?>(null)
        private set

    /** [undo]'s window closed on its own (the repository's signal): stop offering Undo. */
    fun expired(undo: PendingUndo) {
        if (pending === undo) pending = null
    }

    override fun open(name: String) {
        menuFor = name
    }

    override fun dismiss() {
        menuFor = null
    }

    override fun edit(name: String) {
        menuFor = null
        navigate()
    }

    override fun reorder() {
        menuFor = null
        navigate()
    }

    override fun askDelete(name: String) {
        menuFor = null
        confirming = name
    }

    override fun confirmDelete() {
        val name = confirming
        confirming = null
        val repo = repository
        if (name == null || repo == null) return
        // As on the Chat folders screen: started at once and not cancellable, so leaving the chat list mid-delete
        // cannot leave a deleted folder persisted as the selected chip.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val undo =
                withContext(NonCancellable) {
                    withContext(MsgrDb.dispatcher) { repo.delete(name) }?.also {
                        // Persisted before the bar shows, so whatever reads settings next already sees All.
                        moveSelectedChip(context, from = name, to = null)
                    }
                }
            if (undo != null) pending = undo
        }
    }

    override fun cancelDelete() {
        confirming = null
    }

    override fun undo() {
        val undo = pending
        val repo = repository
        if (undo == null || repo == null) return
        pending = null
        // Started at once and not cancellable: an Undo tapped just before leaving still restores the folder.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + MsgrDb.dispatcher) { repo.undo(undo) }
        }
    }
}
