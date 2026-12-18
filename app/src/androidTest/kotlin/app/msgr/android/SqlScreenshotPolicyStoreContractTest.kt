package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlScreenshotPolicyStore
import app.msgr.core.screenshots.RequirementDirection
import app.msgr.core.screenshots.ScreenshotPolicyStore
import app.msgr.core.screenshots.ScreenshotPolicyStoreContractTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's screenshot-policy-store contract against SqlScreenshotPolicyStore over SQLCipher on a device
 * (MSGR-33.9-ANDROID, instrumented half): each test gets its own throwaway database opened with MsgrDb's exact recipe
 * (pragmas + every migration, so 0024's three tables are what the contract writes). Each override re-annotates the
 * inherited contract method for JUnit 4, which is what devices run.
 */
@RunWith(AndroidJUnit4::class)
class SqlScreenshotPolicyStoreContractTest : ScreenshotPolicyStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()

    override fun newStore(): ScreenshotPolicyStore {
        val name = "screenshots-${UUID.randomUUID()}.db"
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return SqlScreenshotPolicyStore(db)
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun anUnknownChatRequiresNothingAndHasNoReports() = super.anUnknownChatRequiresNothingAndHasNoReports()

    @Test
    override fun aNewerDocumentChangesTheRequirementAndAnOlderOneDoesNot() {
        super.aNewerDocumentChangesTheRequirementAndAnOlderOneDoesNot()
    }

    @Test
    override fun anEqualTimestampIsStale() = super.anEqualTimestampIsStale()

    @Test
    override fun aNewerDocumentWithTheSameValueIsUnchangedAndAFirstFalseIsToo() {
        super.aNewerDocumentWithTheSameValueIsUnchangedAndAFirstFalseIsToo()
    }

    @Test
    override fun theTwoDirectionsAndTwoChatsAreIndependent() = super.theTwoDirectionsAndTwoChatsAreIndependent()

    @Test
    override fun eachPeerDeviceKeepsItsOwnNewestLockReport() = super.eachPeerDeviceKeepsItsOwnNewestLockReport()

    @Test
    override fun anyLockedDeviceKeepsThePeerLocked() = super.anyLockedDeviceKeepsThePeerLocked()

    @Test
    override fun theLastSentLockIsRememberedPerPeer() = super.theLastSentLockIsRememberedPerPeer()

    /** The sweep's pre-filter: only a chat whose lock state differs from the one last sent takes the protocol lock. */
    @Test
    fun theSweepPicksOnlyTheChatsWhoseLockStateDiffersFromTheLastSent() {
        val store = newStore() as SqlScreenshotPolicyStore
        store.applyRequirement(MARA, RequirementDirection.Theirs, required = true, timestamp = 1)
        store.applyRequirement(DAD, RequirementDirection.Theirs, required = true, timestamp = 1)
        store.applyRequirement(AMIR, RequirementDirection.Mine, required = true, timestamp = 1)
        store.recordSentLock(MARA, locked = true)
        store.recordSentLock(AMIR, locked = false)

        // Screenshots allowed: Mara (locked, sent locked) and Amir (open, sent open) are unchanged; Dad never sent.
        assertEquals(setOf(DAD), store.peersToTellNow(blockScreenshots = false))
        // Screenshots blocked: nothing is locked, so Mara's sent "locked" now differs and Dad's still unsent.
        assertEquals(setOf(MARA, DAD), store.peersToTellNow(blockScreenshots = true))
    }

    private companion object {
        const val KEY_BYTES = 32
        const val MARA = "00000000-0000-4000-8000-00000000000b"
        const val DAD = "00000000-0000-4000-8000-00000000000c"
        const val AMIR = "00000000-0000-4000-8000-00000000000d"
    }
}
