package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.GroupDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.groups.GroupStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's group-store contract against GroupDao over SQLCipher on a device (MSGR-6.2-ANDROID, instrumented half): each
 * test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration, so 0012's tables
 * and CHECKs are what is exercised), its conversations written through the same ConversationDao a MessageDao reads.
 * Each override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlGroupStoreContractTest : GroupStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStores(): Stores {
        val name = "groups-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        val conversations = ConversationDao(db)
        val messages = MessageDao(db, conversations)
        return Stores(GroupDao(db, conversations, messages), messages)
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun everyFieldRoundTrips() = super.everyFieldRoundTrips()

    @Test
    override fun aRecordWithoutStateOrKeyRoundTrips() = super.aRecordWithoutStateOrKeyRoundTrips()

    @Test
    override fun putReplacesTheRosterWhole() = super.putReplacesTheRosterWhole()

    @Test
    override fun groupConversationIsCreatedOnceAndRetitled() = super.groupConversationIsCreatedOnceAndRetitled()

    @Test
    override fun wipeDeletesTheGroupAndEveryRowOnce() = super.wipeDeletesTheGroupAndEveryRowOnce()

    @Test
    override fun pendingDisbandsAreRememberedUntilCleared() = super.pendingDisbandsAreRememberedUntilCleared()

    private companion object {
        const val KEY_BYTES = 32
    }
}
