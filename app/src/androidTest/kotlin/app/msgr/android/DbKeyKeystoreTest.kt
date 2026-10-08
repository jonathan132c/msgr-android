package app.msgr.android

import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.DbKey
import app.msgr.android.db.MsgrDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/** The first database open creates the "msgr.db" Keystore key, usable without user authentication (AC5). */
@RunWith(AndroidJUnit4::class)
class DbKeyKeystoreTest {
    @get:Rule
    val freshDb = FreshMsgrDbRule()

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Test
    fun theFirstOpenCreatesTheMsgrDbKeystoreKeyWithoutUserAuthentication() {
        // Pins the precondition: an alias left over from an earlier run would make this test pass without an open.
        assertFalse(
            "alias ${DbKey.KEYSTORE_ALIAS} exists before the first open",
            keyStore().containsAlias(DbKey.KEYSTORE_ALIAS),
        )

        runBlocking { MsgrDb.get(targetContext()).withStore { it.containsSession(establishedSession().first) } }

        val keyStore = keyStore()
        assertTrue("no ${DbKey.KEYSTORE_ALIAS} after the first open", keyStore.containsAlias(DbKey.KEYSTORE_ALIAS))
        val key = keyStore.getKey(DbKey.KEYSTORE_ALIAS, null) as SecretKey
        val factory = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
        val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
        assertFalse("KeyInfo.isUserAuthenticationRequired is true", info.isUserAuthenticationRequired)
        assertEquals("key algorithm ${key.algorithm}", KeyProperties.KEY_ALGORITHM_AES, key.algorithm)
        assertEquals("key size ${info.keySize}", AES_256, info.keySize)
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        assertEquals("key purposes ${info.purposes}", purposes, info.purposes and purposes)
    }

    private companion object {
        const val AES_256 = 256
    }
}
