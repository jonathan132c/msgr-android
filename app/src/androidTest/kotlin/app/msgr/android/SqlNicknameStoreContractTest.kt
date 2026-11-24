package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.db.SqlNicknameStore
import app.msgr.core.profile.NicknameStore
import app.msgr.core.profile.NicknameStoreContractTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's nickname-store contract against SqlNicknameStore over SQLCipher on a device (MSGR-18.4-ANDROID, instrumented
 * half): each test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every migration, so
 * 0017's nicknames table is what the contract writes), with the real ProfileDao and ConversationDao the store retitles
 * through. Each override re-annotates the inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlNicknameStoreContractTest : NicknameStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): NicknameStore {
        val name = "nicknames-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return SqlNicknameStore(db, ProfileDao(db, ConversationDao(db)))
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun anUnknownPeerHasNoNickname() = super.anUnknownPeerHasNoNickname()

    @Test
    override fun aFirstChangeIsStoredWithItsTimestamp() = super.aFirstChangeIsStoredWithItsTimestamp()

    @Test
    override fun anEqualTimestampIsIgnored() = super.anEqualTimestampIsIgnored()

    @Test
    override fun anOlderTimestampIsIgnored() = super.anOlderTimestampIsIgnored()

    @Test
    override fun aNewerTimestampReplacesTheNickname() = super.aNewerTimestampReplacesTheNickname()

    @Test
    override fun aRemovalIsStoredAndStillBlocksAnOlderChange() = super.aRemovalIsStoredAndStillBlocksAnOlderChange()

    @Test
    override fun peersAreKeptApart() = super.peersAreKeptApart()

    private companion object {
        const val KEY_BYTES = 32
    }
}
