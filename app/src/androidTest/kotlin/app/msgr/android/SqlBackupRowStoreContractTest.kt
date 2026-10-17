package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.messaging.BackupRowStoreContractTest
import app.msgr.core.messaging.MessageStore
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's secure-backup store contract (MSGR-9.2-ANDROID) against MessageDao over SQLCipher, each store on its own
 * throwaway database opened with MsgrDb's exact recipe (so migration 0011's backup_media is what is exercised). Each
 * override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlBackupRowStoreContractTest : BackupRowStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): MessageStore {
        val name = "backup-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return MessageDao(db, ConversationDao(db))
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun importBackupWritesEveryRowAsGivenAndAllConversationsReadsThemInOrder() {
        super.importBackupWritesEveryRowAsGivenAndAllConversationsReadsThemInOrder()
    }

    @Test
    override fun importBackupRefusesAStoreThatAlreadyHoldsAConversation() {
        super.importBackupRefusesAStoreThatAlreadyHoldsAConversation()
    }

    @Test
    override fun importBackupStreamWritesNothingWhenTheFillRefusesOrThrows() {
        super.importBackupStreamWritesNothingWhenTheFillRefusesOrThrows()
    }

    @Test
    override fun messagesPageReadsBoundedPagesInSentAtThenIdOrder() {
        super.messagesPageReadsBoundedPagesInSentAtThenIdOrder()
    }

    @Test
    override fun archiveImportKeepsCreationOrderAndUpdatesPreviewsWithoutUnreadChanges() {
        super.archiveImportKeepsCreationOrderAndUpdatesPreviewsWithoutUnreadChanges()
    }

    @Test
    override fun reactionsPageReadsEveryAuthorOnceWithBoundedPages() {
        super.reactionsPageReadsEveryAuthorOnceWithBoundedPages()
    }

    @Test
    override fun mediaBackupsAreRecordedOnceAndCleared() {
        super.mediaBackupsAreRecordedOnceAndCleared()
    }

    private companion object {
        const val KEY_BYTES = 32
    }
}
