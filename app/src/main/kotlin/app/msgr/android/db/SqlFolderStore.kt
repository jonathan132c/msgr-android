package app.msgr.android.db

import app.msgr.core.chatlist.DeletedFolder
import app.msgr.core.chatlist.FolderRecord
import app.msgr.core.chatlist.FolderStore

/**
 * :core's [FolderStore] over msgr.db (MSGR-3.14-ANDROID), through [ConversationDao] — the only writer of the folders
 * and conversations tables — so every folder write is one transaction and one chat-list re-read. Blocking: call on
 * [MsgrDb.dispatcher], like every other `…Now` path.
 */
class SqlFolderStore(
    private val dao: ConversationDao,
) : FolderStore {
    override fun folders(): List<FolderRecord> = dao.folderRecordsNow()

    override fun conversationsIn(name: String): Set<String> = dao.conversationsInFolderNow(name)

    override fun deleteFolder(name: String): DeletedFolder? = dao.deleteFolderNow(name)

    override fun restoreFolder(deleted: DeletedFolder): Boolean = dao.restoreFolderNow(deleted)

    override fun renameFolder(
        from: String,
        to: String,
    ): Boolean = dao.renameFolderNow(from, to)

    override fun createFolder(name: String): Boolean = dao.createFolderNow(name)
}
