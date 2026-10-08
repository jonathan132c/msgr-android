package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Chats tab: [ChatListScreen] over msgr.db's [ConversationDao], with the selected chip restored from and saved
 * to [MsgrSettingsStore]. [clock] feeds the time column, so a test can pin "now".
 */
@Composable
fun ChatListRoute(
    onOpenConversation: (String) -> Unit,
    onOpenRequests: () -> Unit,
    clock: () -> Long = System::currentTimeMillis,
) {
    val context = LocalContext.current.applicationContext
    val dao = rememberConversationDao()
    val rows by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    val folders by remember(dao) { dao?.folders ?: emptyFlow() }.collectAsState(initial = null)
    val settings = remember(context) { MsgrSettingsStore.get(context) }
    var filterKey by rememberSaveable { mutableStateOf(settings.selectedFolderChip() ?: ChatFilter.All.key) }
    // The search text is never saved to the instance-state bundle: it can name a person.
    var query by remember { mutableStateOf("") }
    val formatter = remember(clock) { ChatTimeFormatter(clock = clock) }
    val scope = rememberCoroutineScope()

    val folderNames = folders.orEmpty()
    // A remembered folder that has since gone shows All, but only once the folders have actually loaded.
    val selected =
        ChatFilter.fromKey(filterKey).let {
            if (it is ChatFilter.Folder && folders != null && it.name !in folderNames) ChatFilter.All else it
        }
    val setQuery: (String) -> Unit = { query = it }
    val select: (ChatFilter) -> Unit = {
        filterKey = it.key
        settings.setSelectedFolderChip(it.key)
    }
    val openRequests = onOpenRequests
    val actions =
        object : ChatListActions {
            override val row: ChatRowActions = DaoRowActions(dao, scope, onOpenConversation)

            override fun onQueryChange(query: String) = setQuery(query)

            override fun onFilterSelect(filter: ChatFilter) = select(filter)

            override fun onOpenRequests() = openRequests()

            // Camera capture, the overflow menu and folder creation are later tickets; the buttons exist now so
            // the header matches the canvas and has its accessible names.
            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onNewFolder() = Unit
        }
    ChatListScreen(
        ui = ChatListUi(rows = rows, folders = folderNames, filter = selected, query = query),
        actions = actions,
        formatter = formatter,
    )
}

/** Row actions as msgr.db writes; each one bumps the DAO's change counter, so the list re-renders itself. */
private class DaoRowActions(
    private val dao: ConversationDao?,
    private val scope: CoroutineScope,
    private val onOpen: (String) -> Unit,
) : ChatRowActions {
    override fun open(row: ConversationRow) = onOpen(row.id)

    override fun setPinned(
        row: ConversationRow,
        pinned: Boolean,
    ) = write { setPinned(row.id, pinned) }

    override fun setMuted(
        row: ConversationRow,
        muted: Boolean,
    ) = write { setMuted(row.id, muted) }

    override fun markRead(row: ConversationRow) = write { markRead(row.id) }

    override fun moveToFolder(
        row: ConversationRow,
        folder: String?,
    ) = write { moveToFolder(row.id, folder) }

    override fun delete(row: ConversationRow) = write { delete(row.id) }

    private fun write(block: suspend ConversationDao.() -> Unit) {
        val target = dao ?: return
        scope.launch { target.block() }
    }
}

/**
 * msgr.db's [ConversationDao], opened off the main thread on the single-writer dispatcher; null while it opens or
 * when it cannot be opened (logged as an event, never shown — the next composition retries).
 */
@Composable
fun rememberConversationDao(): ConversationDao? {
    val context = LocalContext.current.applicationContext
    val dao by produceState<ConversationDao?>(initialValue = null, context) { value = openDao(context) }
    return dao
}

private suspend fun openDao(context: Context): ConversationDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).conversations }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "chat_list_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.chatlist"
