package app.msgr.android

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.DbKey
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64

/**
 * Protocol state survives a restart and the database key is only ever stored wrapped (MSGR-3.3-ANDROID AC2), and
 * the first open moves the registration identity out of the preferences into key_meta.
 */
@RunWith(AndroidJUnit4::class)
class ProtocolStoreRestartTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule())

    @Test
    fun aSessionWrittenBeforeARestartLoadsByteIdenticalAndTheKeyIsStoredOnlyWrapped() {
        val (address, record) = establishedSession()
        val written = record.serialize()
        runBlocking { MsgrDb.get(targetContext()).withStore { it.storeSession(address, record) } }

        // Relaunch: the activity is recreated, then msgr.db is closed and every object over it dropped, so the
        // next read comes from a freshly opened database and a fresh store instance — what a new process gets.
        ActivityScenario.launch(MainActivity::class.java).use { it.recreate() }
        closeMsgrDb()

        val reloaded = runBlocking { MsgrDb.get(targetContext()).withStore { it.loadSession(address)?.serialize() } }
        assertArrayEquals("session record after restart differs from the one written", written, reloaded)

        val wrapped = checkNotNull(credentialStore().wrappedDbKey()) { "no wrapped database key in msgr.device" }
        val raw = DbKey.unwrap(credentialStore())
        assertEquals("raw key is ${raw.size} bytes", DbKey.KEY_BYTES, raw.size)
        assertFalse("the stored blob IS the raw key", wrapped.blob.contentEquals(raw))
        assertFalse("the stored blob contains the raw key", wrapped.blob.containsSequence(raw))

        // And the preferences FILE holds neither the raw key nor its base64 form (it is EncryptedSharedPreferences).
        val prefsDir = File(targetContext().applicationInfo.dataDir, "shared_prefs")
        val prefsFile = File(prefsDir, "${DeviceCredentialStore.PREFS_NAME}.xml")
        assertTrue("no ${prefsFile.name}", prefsFile.exists())
        val prefsBytes = prefsFile.readBytes()
        assertFalse("${prefsFile.name} contains the raw key", prefsBytes.containsSequence(raw))
        val rawBase64 = Base64.getEncoder().encodeToString(raw).toByteArray(Charsets.ISO_8859_1)
        assertFalse("${prefsFile.name} contains the raw key in base64", prefsBytes.containsSequence(rawBase64))
    }

    @Test
    fun theFirstOpenMovesTheIdentityIntoTheStoreAndOutOfThePreferences() {
        val seededPair =
            checkNotNull(credentialStore().identityKeyPair()) { "SeededCredentialsRule stored no identity" }
        val seededId = checkNotNull(credentialStore().registrationId()) { "SeededCredentialsRule stored no id" }

        val (pair, id) =
            runBlocking {
                MsgrDb.get(targetContext()).withStore { it.identityKeyPair.serialize() to it.localRegistrationId }
            }

        assertArrayEquals("store identity differs from the registered one", seededPair, pair)
        assertEquals("store registration id is $id", seededId, id)
        assertNull("identity key pair still in msgr.device after the move", credentialStore().identityKeyPair())
        assertNull("registration id still in msgr.device after the move", credentialStore().registrationId())
        assertTrue("the move must not unregister the device", credentialStore().exists())

        closeMsgrDb()
        val afterRestart = runBlocking { MsgrDb.get(targetContext()).withStore { it.identityKeyPair.serialize() } }
        assertArrayEquals("identity lost across a restart", seededPair, afterRestart)
    }
}
