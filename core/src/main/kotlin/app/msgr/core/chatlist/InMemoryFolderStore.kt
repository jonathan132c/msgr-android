package app.msgr.core.chatlist

/**
 * A [FolderStore] in memory (MSGR-3.14-ANDROID), for JVM tests of the folder rules; the app's store is SQL over
 * msgr.db. Starts with [initial] folders in that order and no conversations; [file] seeds a conversation.
 */
class InMemoryFolderStore(
    initial: List<String> = emptyList(),
) : FolderStore {
    private val lock = Any()
    private val order = initial.toMutableList()
    private val filed = linkedMapOf<String, String?>()

    /** Adds (or re-files) conversation [id] under [folder], or un-files it when null. */
    fun file(
        id: String,
        folder: String?,
    ) = synchronized(lock) { filed[id] = folder }

    /** Conversation [id]'s folder; null when it is un-filed or does not exist. */
    fun folderOf(id: String): String? = synchronized(lock) { filed[id] }

    /** True when conversation [id] exists (filed or not). */
    fun exists(id: String): Boolean = synchronized(lock) { id in filed }

    override fun folders(): List<FolderRecord> = synchronized(lock) {
        order.mapIndexed { position, name -> FolderRecord(name, position) }
    }

    override fun conversationsIn(name: String): Set<String> = synchronized(lock) {
        filed.filterValues { it == name }.keys.toSet()
    }

    override fun deleteFolder(name: String): DeletedFolder? = synchronized(lock) {
        val position = order.indexOf(name)
        if (position < 0) return null
        val ids = filed.filterValues { it == name }.keys.toSet()
        ids.forEach { filed[it] = null }
        order.removeAt(position)
        DeletedFolder(name, position, ids)
    }

    override fun restoreFolder(deleted: DeletedFolder): Boolean = synchronized(lock) {
        if (deleted.name in order) return false
        order.add(deleted.position.coerceIn(0, order.size), deleted.name)
        deleted.conversationIds.filter { it in filed }.forEach { filed[it] = deleted.name }
        true
    }

    override fun renameFolder(
        from: String,
        to: String,
    ): Boolean = synchronized(lock) {
        val position = order.indexOf(from)
        if (position < 0 || to in order) return false
        order[position] = to
        filed.entries.filter { it.value == from }.forEach { it.setValue(to) }
        true
    }

    override fun createFolder(name: String): Boolean = synchronized(lock) {
        if (name in order) return false
        order.add(name)
        true
    }
}
