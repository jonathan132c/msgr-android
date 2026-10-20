package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.core.messaging.LinkPreviewStoreContractTest
import app.msgr.core.messaging.MessageStore
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's link-preview store contract against MessageDao over SQLCipher on a device (MSGR-5.12-ANDROID, instrumented
 * half): each store gets its own throwaway database opened with MsgrDb's exact recipe (every migration, so 0013's
 * message_link_previews and 0006's attachments are what is exercised). Each override re-annotates the inherited
 * contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlLinkPreviewStoreContractTest : LinkPreviewStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): MessageStore {
        val name = "previews-${UUID.randomUUID()}.db"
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
    override fun aPreviewRoundTripsWithItsRowOnEveryRead() = super.aPreviewRoundTripsWithItsRowOnEveryRead()

    @Test
    override fun aPreviewThumbnailFollowsTheAttachmentLifecycle() = super.aPreviewThumbnailFollowsTheAttachmentLifecycle()

    @Test
    override fun expiryDeletesThePreviewsThumbnailFileThenItsRows() = super.expiryDeletesThePreviewsThumbnailFileThenItsRows()

    @Test
    override fun deletingAMessageTakesItsPreviewWithIt() = super.deletingAMessageTakesItsPreviewWithIt()

    private companion object {
        const val KEY_BYTES = 32
    }
}
