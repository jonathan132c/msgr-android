package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlFolderStore
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.FolderStoreContractTest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's folder-store contract against SqlFolderStore over SQLCipher on a device (MSGR-3.14-ANDROID, instrumented
 * half): each test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration, so
 * 0002's seeded Work/Family are what the contract starts from), conversations written through ConversationDao like
 * production. Each override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlFolderStoreContractTest : FolderStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newFixture(): Fixture {
        val name = "folders-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        val dao = ConversationDao(db)
        return Fixture(
            store = SqlFolderStore(dao),
            file = { id, folder ->
                runBlocking {
                    if (dao.conversationNow(id) == null) {
                        dao.upsert(ConversationRow(id = id, title = id, folder = folder))
                    } else {
                        dao.moveToFolder(id, folder)
                    }
                }
            },
            folderOf = { id -> dao.conversationNow(id)?.folder },
            exists = { id -> dao.conversationNow(id) != null },
        )
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun startsWithTheSeededFoldersInOrder() = super.startsWithTheSeededFoldersInOrder()

    @Test
    override fun deleteCapturesPositionAndIdsUnfilesThemAndCompacts() = super.deleteCapturesPositionAndIdsUnfilesThemAndCompacts()

    @Test
    override fun deletingAnUnknownFolderChangesNothing() = super.deletingAnUnknownFolderChangesNothing()

    @Test
    override fun restorePutsTheFolderBackWhereItWasWithExactlyItsChats() = super.restorePutsTheFolderBackWhereItWasWithExactlyItsChats()

    @Test
    override fun restoreOfTheLastFolderGoesBackToTheEnd() = super.restoreOfTheLastFolderGoesBackToTheEnd()

    @Test
    override fun restoreIsRefusedWhenTheNameWasTakenAgain() = super.restoreIsRefusedWhenTheNameWasTakenAgain()

    @Test
    override fun renameKeepsThePositionAndRefilesEveryChat() = super.renameKeepsThePositionAndRefilesEveryChat()

    @Test
    override fun renameOntoAnExistingNameIsRefused() = super.renameOntoAnExistingNameIsRefused()

    @Test
    override fun createAppendsAndRefusesADuplicate() = super.createAppendsAndRefusesADuplicate()

    private companion object {
        const val KEY_BYTES = 32
    }
}
