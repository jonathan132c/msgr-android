package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlCipherProtocolStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.state.IdentityKeyStore.IdentityChange
import java.security.SecureRandom
import java.util.UUID

/**
 * The identities row SqlCipherProtocolStore writes. libsignal calls saveIdentity after EVERY decrypt, so an unchanged
 * key must not rewrite the row: the rowid (which INSERT OR REPLACE would move) and first_seen_at both stay put.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherIdentityRowTest {
    private val name = "identity-row-${UUID.randomUUID()}.db"
    private val bob = SignalProtocolAddress("bob", 1)
    private var now = 1_000L
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var store: SqlCipherProtocolStore

    @Before
    fun open() {
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        db = MsgrDb.openEncrypted(targetContext(), name, key)
        SqlCipherProtocolStore.seedIdentity(db, IdentityKeyPair.generate().serialize(), 7)
        store = SqlCipherProtocolStore(db) { now }
    }

    @After
    fun delete() {
        db.close()
        targetContext().deleteDatabase(name)
    }

    @Test
    fun savingAnUnchangedKeyDoesNotRewriteTheRow() {
        val key = IdentityKeyPair.generate().publicKey
        assertEquals(IdentityChange.NEW_OR_UNCHANGED, store.saveIdentity(bob, key))
        val first = row()

        now = 2_000L
        assertEquals(IdentityChange.NEW_OR_UNCHANGED, store.saveIdentity(bob, key))

        assertEquals("unchanged key must not be re-inserted (REPLACE moves the rowid)", first, row())
    }

    @Test
    fun confirmingAFlaggedUnchangedKeyClearsTheFlagAndKeepsFirstSeen() {
        store.saveIdentity(bob, IdentityKeyPair.generate().publicKey)
        now = 2_000L
        val changed = IdentityKeyPair.generate().publicKey
        assertEquals(IdentityChange.REPLACED_EXISTING, store.saveIdentity(bob, changed))
        val flagged = row()
        assertFalse(flagged.trusted)
        assertEquals(2_000L, flagged.firstSeenAt)

        now = 3_000L
        store.confirmIdentity(bob, changed)

        val confirmed = row()
        assertTrue(confirmed.trusted)
        assertEquals(flagged.copy(trusted = true), confirmed)
    }

    private data class Row(
        val rowid: Long,
        val trusted: Boolean,
        val firstSeenAt: Long,
    )

    private fun row(): Row = db
        .query(
            "SELECT rowid, trusted, first_seen_at FROM identities WHERE address = ? AND device_id = ?",
            arrayOf<Any?>(bob.name, bob.deviceId),
        ).use {
            check(it.moveToFirst()) { "no identities row for $bob" }
            Row(it.getLong(0), it.getInt(1) != 0, it.getLong(2))
        }
}
