package app.msgr.core.chatlist

/** A user folder and its place in the chip row (0 = first after All). */
data class FolderRecord(
    val name: String,
    val position: Int,
)

/** What deleting a folder removed: exactly enough to put it back where it was, holding the same chats. */
data class DeletedFolder(
    val name: String,
    val position: Int,
    val conversationIds: Set<String>,
)

/**
 * The folders table and the conversations filed in it (MSGR-3.14-ANDROID), as the folder rules need them. Every write
 * is ONE transaction in a persistent store, so a folder is never half deleted, half restored or half renamed. A
 * folder's identity is its name: conversations point at it by name, and the chat list persists a chip by name.
 */
interface FolderStore {
    /** Every user folder in chip order (position, then name). */
    fun folders(): List<FolderRecord>

    /** The ids of the conversations filed under [name]. */
    fun conversationsIn(name: String): Set<String>

    /**
     * Deletes [name] atomically: captures its position and the ids filed under it, un-files them (folder = NULL — the
     * chats themselves stay), removes the folders row and closes the gap in the positions. Null when there is no such
     * folder (nothing changes).
     */
    fun deleteFolder(name: String): DeletedFolder?

    /**
     * Puts [deleted] back atomically: reopens its position (clamped to the end), re-inserts it and re-files exactly the
     * captured conversations that still exist. False, changing nothing, when a folder of that name exists again.
     */
    fun restoreFolder(deleted: DeletedFolder): Boolean

    /** Renames [from] to [to] and re-files every conversation that pointed at [from]; false when either name fails. */
    fun renameFolder(
        from: String,
        to: String,
    ): Boolean

    /** Adds [name] at the end of the chip row; false when a folder of that name already exists. */
    fun createFolder(name: String): Boolean
}

/** What [FolderRepository.undo] did; each refusal is its own value so a caller (and a test) can tell them apart. */
enum class UndoResult {
    /** The folder is back at its old position with the conversations it held. */
    Restored,

    /** The 5 s window passed: the deletion stands. */
    Expired,

    /** A later delete or an explicit [FolderRepository.commit] closed this window early: the deletion stands. */
    Stopped,

    /** A folder of the same name was created meanwhile; the deletion stands rather than merge two folders. */
    NameTaken,
}

/** The outcome of creating or renaming a folder. */
sealed interface FolderNameResult {
    /** Done; [name] is the trimmed name now stored. */
    data class Saved(
        val name: String,
    ) : FolderNameResult

    /** The name is empty once trimmed. */
    data object Blank : FolderNameResult

    /** Another folder already has the name. */
    data object Taken : FolderNameResult

    /** The folder being renamed no longer exists. */
    data object Missing : FolderNameResult
}

/**
 * One delete's undo window: the captured [deleted] folder and the [deadline] (on the repository's clock) before which
 * [FolderRepository.undo] may still restore it. Compared by identity: each delete gets its own window.
 */
class PendingUndo internal constructor(
    val deleted: DeletedFolder,
    val deadline: Long,
)

/**
 * The chat-folder rules shared by the Chat folders screen (MSGR-3.14-ANDROID) and the chip's folder menu
 * (MSGR-3.15-ANDROID): delete with a [UNDO_WINDOW_MS] undo, create and rename with their name rules. Pure JVM over
 * [store] and an injected [clock], so the window's boundaries test on a pinned clock. Folders are local to this
 * device: this class takes no transport of any kind, so no path from it can reach the network.
 *
 * Only one undo window is open at a time: a new delete closes the previous one. Blocking — the store call runs on the
 * caller's thread (msgr.db's single writer in the app). The writers (delete, undo, commit) are serialized on one lock
 * held across their store transaction; [canUndo] never takes it (MSGR-11.49-ANDROID), so the undo bar's main-thread
 * poll answers at once instead of waiting out a write.
 */
class FolderRepository(
    private val store: FolderStore,
    private val clock: () -> Long,
) {
    private val lock = Any()

    // Read lock-free by canUndo. Every writer clears it BEFORE its store call, so a poll during a write answers false.
    @Volatile
    private var open: PendingUndo? = null

    /** Every user folder in chip order. */
    fun folders(): List<FolderRecord> = store.folders()

    /**
     * Deletes folder [name] (its chats stay, un-filed) and opens its undo window, closing any earlier one. Null when
     * there is no such folder.
     */
    fun delete(name: String): PendingUndo? = synchronized(lock) {
        open = null
        val deleted = store.deleteFolder(name) ?: return null
        PendingUndo(deleted, clock() + UNDO_WINDOW_MS).also { open = it }
    }

    /**
     * True while [pending] can still be undone: it is the open window and its deadline has not been reached. Never
     * blocks on a running delete or undo; [undo] itself re-checks under the lock.
     */
    fun canUndo(pending: PendingUndo): Boolean = open === pending && clock() < pending.deadline

    /** Restores [pending]'s folder if its window is still open; see [UndoResult] for the refusals. */
    fun undo(pending: PendingUndo): UndoResult = synchronized(lock) {
        if (open !== pending) return UndoResult.Stopped
        open = null
        when {
            clock() >= pending.deadline -> UndoResult.Expired
            store.restoreFolder(pending.deleted) -> UndoResult.Restored
            else -> UndoResult.NameTaken
        }
    }

    /** Closes the open undo window, if any: its deletion stands (leaving the screen, a second delete). */
    fun commit() = synchronized(lock) { open = null }

    /** Creates a folder named [raw] (trimmed) at the end of the chip row. */
    fun create(raw: String): FolderNameResult {
        val name = normalize(raw) ?: return FolderNameResult.Blank
        // The store refuses an existing name itself, so the check and the insert cannot race apart.
        return if (store.createFolder(name)) FolderNameResult.Saved(name) else FolderNameResult.Taken
    }

    /** Renames folder [from] to [raw] (trimmed), re-filing its chats; the same name again is a saved no-op. */
    fun rename(
        from: String,
        raw: String,
    ): FolderNameResult {
        val name = normalize(raw) ?: return FolderNameResult.Blank
        val names = store.folders().map { it.name }
        return when {
            from !in names -> FolderNameResult.Missing
            name == from -> FolderNameResult.Saved(name)
            name in names -> FolderNameResult.Taken
            store.renameFolder(from, name) -> FolderNameResult.Saved(name)
            else -> FolderNameResult.Taken
        }
    }

    /** The undo window and the name rules. */
    companion object {
        /** How long a deleted folder can be restored: the ticket's 5 seconds. */
        const val UNDO_WINDOW_MS = 5_000L

        /** [raw] trimmed, or null when nothing is left. */
        fun normalize(raw: String): String? = raw.trim().ifEmpty { null }
    }
}
