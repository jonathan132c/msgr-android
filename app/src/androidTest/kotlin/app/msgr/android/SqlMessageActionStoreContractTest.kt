package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.messaging.MessageActionStoreContractTest
import app.msgr.core.messaging.MessageStore
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's reactions/edits/pins/requests/blocks store contract (MSGR-5.6-ANDROID) against MessageDao over SQLCipher,
 * each store on its own throwaway database opened with MsgrDb's exact recipe (so migration 0010 is what is
 * exercised). Each override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlMessageActionStoreContractTest : MessageActionStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): MessageStore {
        val name = "actions-${UUID.randomUUID()}.db"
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
    override fun findMessageMatchesConversationSenderAndSentAtOnly() = super.findMessageMatchesConversationSenderAndSentAtOnly()

    @Test
    override fun aReactionPerAuthorIsReplacedAndRemoved() = super.aReactionPerAuthorIsReplacedAndRemoved()

    @Test
    override fun anEditReplacesTheBodySetsEditedAtAndKeepsTheOldBody() = super.anEditReplacesTheBodySetsEditedAtAndKeepsTheOldBody()

    @Test
    override fun pinsAreKeptPerConversationOldestFirstAndAPinKeepsItsFirstTime() = super.pinsAreKeptPerConversationOldestFirstAndAPinKeepsItsFirstTime()

    @Test
    override fun requestAndBlockedFlagsAreStoredOnTheConversation() = super.requestAndBlockedFlagsAreStoredOnTheConversation()

    @Test
    override fun blockingAnUnknownAciCreatesAHiddenConversationAndUnblockingOneIsANoOp() = super.blockingAnUnknownAciCreatesAHiddenConversationAndUnblockingOneIsANoOp()

    @Test
    override fun reportsAreRecordedPerAciLatestFirst() = super.reportsAreRecordedPerAciLatestFirst()

    private companion object {
        const val KEY_BYTES = 32
    }
}
