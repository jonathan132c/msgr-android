package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.rememberScreenshotFlags
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupStatus
import app.msgr.core.profile.ScreenshotWarning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Chats tab: [ChatListScreen] over msgr.db's [ConversationDao], with the selected chip restored from and saved
 * to [MsgrSettingsStore]. Both stores are opened off the main thread (Keystore IPC never runs in a composition), so
 * a stored chip that is still loading shows All until the store arrives. [clock] feeds the time column, so a test
 * can pin "now". [onFolderMenuChange] gets the menu's dismiss while a folder menu is drawn and null otherwise (also
 * when the route leaves), so the shell can carry the menu's modality over the FAB and tab bar it owns
 * (MSGR-11.53-ANDROID). The header's Camera button opens the camera through [onOpenCamera] (MSGR-31.3-ANDROID).
 */
// detekt LongParameterList: one callback per shell destination the list opens; the defaults keep test call sites short.
@Suppress("LongParameterList", "LongMethod")
@Composable
fun ChatListRoute(
    onOpenConversation: (String) -> Unit,
    onOpenRequests: () -> Unit,
    onEditFolders: () -> Unit = {},
    clock: () -> Long = System::currentTimeMillis,
    onFolderMenuChange: ((() -> Unit)?) -> Unit = {},
    onOpenCamera: () -> Unit = {},
    onOpenPhotos: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val dao = rememberConversationDao()
    val rows by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    val folders by remember(dao) { dao?.folders ?: emptyFlow() }.collectAsState(initial = null)
    // MSGR-2.14-ANDROID: contacts' picture versions; each composed row decodes its own peer's, again only on a change.
    val avatarVersions = rememberAvatarVersions()
    val settings = rememberSettingsStore()
    // Only the user's in-session choice is saved; until they pick one, the stored chip (once loaded) applies.
    var filterKey by rememberSaveable { mutableStateOf<String?>(null) }
    // The search text is never saved to the instance-state bundle: it can name a person.
    var query by remember { mutableStateOf("") }
    val formatter = remember(clock) { ChatTimeFormatter(clock = clock) }
    val scope = rememberCoroutineScope()
    // MSGR-3.20-ANDROID: building the messaging runtime seeds the pinned Note to Self row, so the Chats tab asks for it
    // rather than wait for a foreground trigger; no credential or a failure (logged) seeds nothing, and neither does
    // a Note to Self the user deleted (MSGR-11.88-ANDROID). MSGR-22.1-ANDROID: it also holds the shared typing map.
    val runtime = rememberMessagingRuntime(context)
    val typing = rememberChatListTyping(runtime, rows)
    // MSGR-33.9-ANDROID: rows locked on this phone show "Locked: screenshots allowed" instead of a preview.
    val locked = rememberLockedChats(rows)
    val removal = rememberConversationRemoval(context, runtime)
    // MSGR-33.6-ANDROID: the rows whose person's stored flag opened to true; follows msgr.db, so the dot comes and goes
    // while the list is open. Gated by :core's one rule: a group or Note to Self is never in it.
    val flags = rememberScreenshotFlags()
    val screenshotsAllowed =
        remember(rows, flags) {
            rows.orEmpty().filter { ScreenshotWarning.shows(it.kind, it.peerAci, flags) }.mapTo(HashSet()) { it.id }
        }

    // A remembered folder that has since gone shows All, but only once the folders have actually loaded.
    val selected =
        ChatFilter.fromKey(effectiveChipKey(filterKey, settings?.selectedFolderChip())).let {
            if (it is ChatFilter.Folder && folders?.contains(it.name) == false) ChatFilter.All else it
        }
    val setQuery: (String) -> Unit = { query = it }
    val select: (ChatFilter) -> Unit = {
        filterKey = it.key
        // load() hands back the open store at once; if it is still opening, this waits rather than drop the write.
        scope.launch { openSettings(context)?.setSelectedFolderChip(it.key) }
    }
    // A chosen chip whose folder was deleted (or renamed) on the Chat folders screen (MSGR-3.14-ANDROID) is dropped,
    // so the stored chip — which that screen already moved to All (or the new name) — applies, and an undo that brings
    // the folder back does not silently re-select a chip the settings no longer hold.
    val chosenFolderGone =
        ChatFilter.fromKey(filterKey).let { it is ChatFilter.Folder && folders?.contains(it.name) == false }
    LaunchedEffect(chosenFolderGone) { if (chosenFolderGone) filterKey = null }
    val menu = rememberFolderMenuController(dao, onEditFolders)
    // The folder counts feed only an open menu's header, so the GROUP BY query runs on msgr.db's single writer only
    // while a menu is open; closing it stops the collection and forgets the counts (null = not read yet), so the next
    // menu shows no count until this opening's first read arrives — never "0 chats" nor a count from an earlier one.
    val menuOpen = menu.menuFor != null
    val counts by remember(dao, menuOpen) {
        val source = dao?.folderCounts
        if (menuOpen && source != null) source else flowOf(null)
    }.collectAsState(initial = null)
    val actions =
        object : ChatListActions {
            private val openRequests = onOpenRequests
            private val editFolders = onEditFolders
            override val row: ChatRowActions = DaoRowActions(dao, scope, onOpenConversation, runtime, removal::ask)

            override val folderMenu: FolderMenuActions = menu

            override fun onQueryChange(query: String) = setQuery(query)

            override fun onFilterSelect(filter: ChatFilter) = select(filter)

            override fun onOpenRequests() = openRequests()

            // MSGR-31.3-ANDROID: the full-screen camera.
            override fun onCamera() = onOpenCamera()

            override val onPhotos = onOpenPhotos

            // The overflow menu is a later ticket; the button exists now so the header matches the canvas.
            override fun onMoreOptions() = Unit

            override fun onEditFolders() = editFolders()
        }
    val ui =
        ChatListUi(
            rows = rows,
            folders = folders.orEmpty(),
            filter = selected,
            query = query,
            folderCounts = counts,
            folderMenu = menu.menuFor,
            confirmDelete = menu.confirming,
            undoName = menu.pending?.deleted?.name,
            typing = typing,
            screenshotsAllowed = screenshotsAllowed,
            locked = locked,
        )
    ReportFolderMenu(drawn = openMenuFolder(ui) != null, menu = menu, onChange = onFolderMenuChange)
    ChatListScreen(
        ui = ui,
        actions = actions,
        formatter = formatter,
        photo = { peer -> rememberContactAvatar(peer, avatarVersions[peer]) },
    )
}

/**
 * Tells the shell whether a folder menu is [drawn] — the same rule as the screen's scrim — handing it [menu]'s
 * dismiss, and null once the menu closes or the route leaves (MSGR-11.53-ANDROID).
 */
@Composable
private fun ReportFolderMenu(
    drawn: Boolean,
    menu: FolderMenuActions,
    onChange: ((() -> Unit)?) -> Unit,
) {
    val report by rememberUpdatedState(onChange)
    DisposableEffect(drawn, menu) {
        report(if (drawn) menu::dismiss else null)
        onDispose { report(null) }
    }
}

/** Row actions as msgr.db writes; each one bumps the DAO's change counter, so the list re-renders itself. */
private class DaoRowActions(
    private val dao: ConversationDao?,
    private val scope: CoroutineScope,
    private val onOpen: (String) -> Unit,
    private val runtime: MessagingRuntime?,
    private val askRemoval: (ConversationRow, Boolean) -> Unit,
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

    override fun delete(row: ConversationRow) = askRemoval(row, false)

    override fun disband(row: ConversationRow) = askRemoval(row, true)

    override fun canDisband(row: ConversationRow) = when {
        runtime == null -> flowOf(false)
        row.kind == ConversationKind.Direct -> flowOf(row.peerAci != null)
        row.kind == ConversationKind.Group ->
            runtime.groups.observe(row.id).map {
                it?.status == GroupStatus.Active && it.roleOf(runtime.selfAci) == GroupRole.Admin
            }
        else -> flowOf(false)
    }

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
    val dao by produceState<ConversationDao?>(initialValue = null, context) {
        value = openConversationDao(context, "chat_list_db_open_failed")
    }
    return dao
}

/**
 * The ONE opener of msgr.db's [ConversationDao] off the main thread, on the single-writer dispatcher; null when it
 * cannot be opened, logged as [failureEvent] (MSGR-11.90-ANDROID: shared with the contact profile's load seam).
 */
internal suspend fun openConversationDao(context: Context, failureEvent: String): ConversationDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).conversations }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, failureEvent, e)
    null
}

/** The chip to show: the user's in-session [chosen] key, else the [stored] one, else All. */
internal fun effectiveChipKey(
    chosen: String?,
    stored: String?,
): String = chosen ?: stored ?: ChatFilter.All.key

/**
 * The app's [MsgrSettingsStore], opened off the main thread; it starts as the already-open store when MainActivity's
 * warm-up has finished (so the stored chip shows on the first frame), and is null while it opens or when it cannot
 * be opened (logged as an event, never shown).
 */
@Composable
private fun rememberSettingsStore(): MsgrSettingsStore? {
    val context = LocalContext.current.applicationContext
    val settings by produceState(initialValue = MsgrSettingsStore.peek(), context) { value = openSettings(context) }
    return settings
}

internal suspend fun openSettings(context: Context): MsgrSettingsStore? = try {
    MsgrSettingsStore.load(context)
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "chat_list_settings_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.chatlist"
