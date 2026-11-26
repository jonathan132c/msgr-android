package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.StoryDao
import app.msgr.core.stories.StoryStore
import app.msgr.core.stories.StoryStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's story-store contract against StoryDao over SQLCipher on a device (MSGR-23.2-ANDROID, instrumented half):
 * each test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration, so 0018's
 * stories table is what the contract writes). Each override re-annotates the inherited contract method for JUnit 4.
 */
@RunWith(AndroidJUnit4::class)
class SqlStoryStoreContractTest : StoryStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): StoryStore {
        val name = "stories-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return StoryDao(db)
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun everyFieldReadsBackAsWritten() = super.everyFieldReadsBackAsWritten()

    @Test
    override fun aRepeatedAuthorAndTimestampIsRefused() = super.aRepeatedAuthorAndTimestampIsRefused()

    @Test
    override fun markViewedSetsOnlyThatStory() = super.markViewedSetsOnlyThatStory()

    @Test
    override fun viewedIsIdempotentIsolatedAndNeverRevivesMissingRows() = super.viewedIsIdempotentIsolatedAndNeverRevivesMissingRows()

    @Test
    override fun expiryDeletesAtExpiresAtNotBefore() = super.expiryDeletesAtExpiresAtNotBefore()

    @Test
    override fun deleteAllEmptiesTheTableAndReturnsEveryRow() = super.deleteAllEmptiesTheTableAndReturnsEveryRow()

    @Test
    override fun deleteRemovesOnlyThatStory() = super.deleteRemovesOnlyThatStory()

    @Test
    override fun findReadsOnlyThatStory() = super.findReadsOnlyThatStory()

    private companion object {
        const val KEY_BYTES = 32
    }
}
