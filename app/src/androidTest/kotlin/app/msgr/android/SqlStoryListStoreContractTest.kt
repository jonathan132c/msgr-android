package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.StoryListDao
import app.msgr.core.stories.StoryListStore
import app.msgr.core.stories.StoryListStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's custom-story-list contract against StoryListDao over SQLCipher on a device (MSGR-23.8-ANDROID, instrumented
 * half): each test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration, so
 * 0024's story_lists table is what the contract writes). Each override re-annotates the inherited contract method for
 * JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlStoryListStoreContractTest : StoryListStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): StoryListStore {
        val name = "story-lists-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return StoryListDao(db)
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun aFreshStoreHasNoLists() = super.aFreshStoreHasNoLists()

    @Test
    override fun aListReadsBackWithItsNameAndItsAcisInOrder() = super.aListReadsBackWithItsNameAndItsAcisInOrder()

    @Test
    override fun anUnknownIdReadsAsNull() = super.anUnknownIdReadsAsNull()

    @Test
    override fun aSecondPutOfAnIdReplacesItInPlace() = super.aSecondPutOfAnIdReplacesItInPlace()

    @Test
    override fun listsKeepTheOrderTheyWereFirstSavedIn() = super.listsKeepTheOrderTheyWereFirstSavedIn()

    @Test
    override fun deleteRemovesOnlyItsOwnList() = super.deleteRemovesOnlyItsOwnList()

    @Test
    override fun anEmptyListAndAnAciWithQuotesSurviveTheCodec() = super.anEmptyListAndAnAciWithQuotesSurviveTheCodec()

    private companion object {
        const val KEY_BYTES = 32
    }
}
