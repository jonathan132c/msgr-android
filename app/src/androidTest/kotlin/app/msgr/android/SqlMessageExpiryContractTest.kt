package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.messaging.MessageExpiryContractTest
import app.msgr.core.messaging.MessageStore
import app.msgr.core.settings.SettingKeys
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's disappearing-message store contract against MessageDao over SQLCipher on a device (MSGR-5.2-ANDROID,
 * instrumented half): a throwaway database per store, opened with MsgrDb's exact recipe so migration 0009's columns
 * are what is exercised. default_timer_s is written into that database's settings table, where ConversationDao reads
 * it when it creates a conversation. Each override re-annotates the inherited method for JUnit 4.
 */
@RunWith(AndroidJUnit4::class)
class SqlMessageExpiryContractTest : MessageExpiryContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(defaultTimerSeconds: Int): MessageStore {
        val name = "expiry-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        if (defaultTimerSeconds != 0) {
            db.execSQL(
                "INSERT INTO settings (key, value) VALUES (?, ?)",
                arrayOf<Any?>(SettingKeys.DEFAULT_TIMER_S, defaultTimerSeconds.toString()),
            )
        }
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
    override fun theExpiryColumnsRoundTrip() = super.theExpiryColumnsRoundTrip()

    @Test
    override fun markIncomingReadStartsTheCountdownOfATimedRowOnly() = super.markIncomingReadStartsTheCountdownOfATimedRowOnly()

    @Test
    override fun markConversationReadStartsTheCountdownOfEverySendersRows() = super.markConversationReadStartsTheCountdownOfEverySendersRows()

    @Test
    override fun aReceiptLeavesAnOutgoingExpireAtAlone() = super.aReceiptLeavesAnOutgoingExpireAtAlone()

    @Test
    override fun expiredMessagesAreThoseDueAndDeleteTakesTheirAttachmentsAndOutboxRows() = super.expiredMessagesAreThoseDueAndDeleteTakesTheirAttachmentsAndOutboxRows()

    @Test
    override fun deleteTakesTheReactionsEditsAndPinOfTheExpiredRowOnly() = super.deleteTakesTheReactionsEditsAndPinOfTheExpiredRowOnly()

    @Test
    override fun setPreviewRewritesOrClearsThePreviewOnly() = super.setPreviewRewritesOrClearsThePreviewOnly()

    @Test
    override fun expiredMessagesReadsAtMostLimitRowsEarliestDueFirst() = super.expiredMessagesReadsAtMostLimitRowsEarliestDueFirst()

    @Test
    override fun deletingAQuotedMessageClearsTheQuotedTextInItsReplies() = super.deletingAQuotedMessageClearsTheQuotedTextInItsReplies()

    @Test
    override fun olderMessagesPagesBackThroughTheHistory() = super.olderMessagesPagesBackThroughTheHistory()

    @Test
    override fun setPreviewsWritesEveryNamedConversation() = super.setPreviewsWritesEveryNamedConversation()

    @Test
    override fun aNewConversationStartsWithTheDefaultTimer() = super.aNewConversationStartsWithTheDefaultTimer()

    private companion object {
        const val KEY_BYTES = 32
    }
}
