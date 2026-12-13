package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.MessageStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's message-store contract against MessageDao over SQLCipher on a device (MSGR-3.6-ANDROID, instrumented
 * half): each store gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration,
 * so 0004's CHECK and columns are what is exercised). The calls run on the test thread: the database is private to
 * the test, so there is no single-writer dispatcher to respect. Each override re-annotates the inherited contract
 * method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlMessageStoreContractTest : MessageStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): MessageStore {
        val name = "messages-${UUID.randomUUID()}.db"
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
    override fun directConversationIsCreatedOnceAndFoundAgain() = super.directConversationIsCreatedOnceAndFoundAgain()

    @Test
    override fun findDirectConversationIsALookupOnly() = super.findDirectConversationIsALookupOnly()

    @Test
    override fun aConversationCreatedAsARequestIsOneAndAnExistingOneIsUnchanged() = super.aConversationCreatedAsARequestIsOneAndAnExistingOneIsUnchanged()

    @Test
    override fun aMessageRoundTripsEveryColumn() = super.aMessageRoundTripsEveryColumn()

    @Test
    override fun aRepeatedIncomingMessageIsIgnored() = super.aRepeatedIncomingMessageIsIgnored()

    @Test
    override fun aStoryQuoteRoundTripsWithItsTextAndIsDeletedWithIt() = super.aStoryQuoteRoundTripsWithItsTextAndIsDeletedWithIt()

    @Test
    override fun aStoryQuoteExcerptIsScrubbedAtExpiryAndOnClear() = super.aStoryQuoteExcerptIsScrubbedAtExpiryAndOnClear()

    @Test
    override fun aStoryReactionRowRoundTripsAndIsNeitherPreviewNorUnread() = super.aStoryReactionRowRoundTripsAndIsNeitherPreviewNorUnread()

    @Test
    override fun anIncomingTextBecomesThePreviewAndCountsAsUnread() = super.anIncomingTextBecomesThePreviewAndCountsAsUnread()

    @Test
    override fun messagesComeBackOldestFirst() = super.messagesComeBackOldestFirst()

    @Test
    override fun latestMessagesIsTheNewestWindowOldestFirst() = super.latestMessagesIsTheNewestWindowOldestFirst()

    @Test
    override fun aStatusNeverMovesBackwards() = super.aStatusNeverMovesBackwards()

    @Test
    override fun aConversationsLastStatusFollowsItsNewestMessage() = super.aConversationsLastStatusFollowsItsNewestMessage()

    @Test
    override fun aReceiptOnlyMovesTheNamedMessagesOfThatSender() = super.aReceiptOnlyMovesTheNamedMessagesOfThatSender()

    @Test
    override fun aReceiptNamingNoTimestampsChangesNothing() = super.aReceiptNamingNoTimestampsChangesNothing()

    @Test
    override fun failedIsStickyUntilRetryAndRetryKeepsSentAt() = super.failedIsStickyUntilRetryAndRetryKeepsSentAt()

    @Test
    override fun aSentMessageNeverBecomesFailed() = super.aSentMessageNeverBecomesFailed()

    @Test
    override fun markIncomingReadReturnsEachUnreadTimestampOnceAndClearsTheCount() = super.markIncomingReadReturnsEachUnreadTimestampOnceAndClearsTheCount()

    @Test
    override fun theExpireTimerIsStoredOnTheConversation() = super.theExpireTimerIsStoredOnTheConversation()

    @Test
    override fun theOutboxHandsOutDueRowsEarliestFirst() = super.theOutboxHandsOutDueRowsEarliestFirst()

    @Test
    override fun anEnvelopeGuidIsRecordedWithItsInsert() = super.anEnvelopeGuidIsRecordedWithItsInsert()

    @Test
    override fun aDuplicateInsertStillRecordsItsGuid() = super.aDuplicateInsertStillRecordsItsGuid()

    @Test
    override fun recordProcessedKeepsTheFirstRowAndItsQuarantineFlag() = super.recordProcessedKeepsTheFirstRowAndItsQuarantineFlag()

    @Test
    override fun pruneDeletesOnlyRowsOlderThanTheCutoff() = super.pruneDeletesOnlyRowsOlderThanTheCutoff()

    @Test
    override fun aSafetyNumberChangeNoticeRoundTripsAndIsNeitherPreviewNorUnread() = super.aSafetyNumberChangeNoticeRoundTripsAndIsNeitherPreviewNorUnread()

    @Test
    override fun aMembersAddedRowRoundTripsItsNamesAndIsNeitherPreviewNorUnread() = super.aMembersAddedRowRoundTripsItsNamesAndIsNeitherPreviewNorUnread()

    @Test
    override fun attachmentsArePersistedWithTheirRowInPointerOrder() = super.attachmentsArePersistedWithTheirRowInPointerOrder()

    @Test
    override fun setAttachmentStateMovesOneAttachmentAndPendingDownloadsFollows() = super.setAttachmentStateMovesOneAttachmentAndPendingDownloadsFollows()

    @Test
    override fun latestMessagesCarriesEachRowsAttachments() = super.latestMessagesCarriesEachRowsAttachments()

    @Test
    override fun attachmentRowsSetTheirOwnPreviews() = super.attachmentRowsSetTheirOwnPreviews()

    @Test
    override fun callRowsSetTheirOwnPreviewsAndAreNeverRead() = super.callRowsSetTheirOwnPreviewsAndAreNeverRead()

    @Test
    override fun aCallIdIsStoredOnceWhateverItsTerminalCallbacks() = super.aCallIdIsStoredOnceWhateverItsTerminalCallbacks()

    @Test
    override fun aCallIdIsDedupedPerPeerNotAcrossPeers() = super.aCallIdIsDedupedPerPeerNotAcrossPeers()

    @Test
    override fun callHistoryIsEveryCallRowNewestFirstWithItsConversation() = super.callHistoryIsEveryCallRowNewestFirstWithItsConversation()

    @Test
    override fun callHistoryIsEmptyWithoutCallRows() = super.callHistoryIsEmptyWithoutCallRows()

    @Test
    override fun declinedAndUnansweredCallsAreNeverUnread() = super.declinedAndUnansweredCallsAreNeverUnread()

    private companion object {
        const val KEY_BYTES = 32
    }
}
