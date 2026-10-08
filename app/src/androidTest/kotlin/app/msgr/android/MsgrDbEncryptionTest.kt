package app.msgr.android

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import java.util.UUID

/**
 * msgr.db is ciphertext on disk (MSGR-3.3-ANDROID AC1): a session record written through SqlCipherProtocolStore is
 * not in the file's bytes, and the platform's own SQLite cannot even read the file.
 */
@RunWith(AndroidJUnit4::class)
class MsgrDbEncryptionTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule())

    @Test
    fun aStoredSessionRecordIsNotInTheFileAndThePlatformCannotOpenIt() {
        val (address, record) = establishedSession()
        val recordBytes = record.serialize()
        runBlocking { MsgrDb.get(targetContext()).withStore { it.storeSession(address, record) } }
        val stored = runBlocking { MsgrDb.get(targetContext()).withStore { it.loadSession(address)?.serialize() } }
        assertArrayEquals("the record did not round-trip through the store", recordBytes, stored)
        closeMsgrDb()

        val file = targetContext().getDatabasePath(MsgrDb.NAME)
        // Pins the scan to the real file: a missing or empty file must not pass vacuously.
        assertTrue("no ${MsgrDb.NAME} at ${file.path}", file.exists())
        val bytes = file.readBytes()
        assertTrue("${file.name} is only ${bytes.size} bytes", bytes.size > recordBytes.size)
        assertTrue("record is only ${recordBytes.size} bytes", recordBytes.size >= MIN_RECORD_BYTES)
        assertFalse("${file.name} contains the session record in plaintext", bytes.containsSequence(recordBytes))
        val text = String(bytes, Charsets.ISO_8859_1)
        assertFalse("${file.name} has a plaintext SQLite header", text.startsWith("SQLite format 3"))
        assertFalse("${file.name} contains schema text in plaintext", text.contains("CREATE TABLE"))

        // The platform's corruption handler deletes a "corrupt" file it fails to open, so open a byte-identical COPY
        // in a directory it cannot write to: the copy survives, and a retry reports the same "not a database".
        val dir = File(targetContext().cacheDir, "notadb-${UUID.randomUUID()}").apply { mkdirs() }
        val copy = File(dir, MsgrDb.NAME)
        file.copyTo(copy)
        assertArrayEquals("the copy differs from ${file.name}", bytes, copy.readBytes())
        assertTrue("could not make ${dir.path} read-only", dir.setWritable(false, false))
        try {
            val error =
                assertThrows(SQLiteException::class.java) {
                    SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
                    }
                }
            assertTrue(
                "platform open failed with ${error.javaClass.simpleName}: ${error.message}",
                error.message.orEmpty().contains("not a database"),
            )
        } finally {
            dir.setWritable(true, false)
            dir.deleteRecursively()
        }
    }

    @Test
    fun everyConnectionRunsWithMemorySecurityAndSecureDelete() {
        val name = "pragmas-${UUID.randomUUID()}.db"
        val db = MsgrDb.openEncrypted(targetContext(), name, ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
        try {
            val memorySecurity =
                db.query("PRAGMA cipher_memory_security").use { if (it.moveToFirst()) it.getString(0) else null }
            val secureDelete = db.query("PRAGMA secure_delete").use { if (it.moveToFirst()) it.getInt(0) else null }
            assertEquals("cipher_memory_security is $memorySecurity", "1", memorySecurity)
            assertEquals("secure_delete is $secureDelete", 1, secureDelete)
        } finally {
            db.close()
            targetContext().deleteDatabase(name)
        }
    }

    private companion object {
        const val KEY_BYTES = 32

        /** A real session record is hundreds of bytes; anything this small would make the absence check weak. */
        const val MIN_RECORD_BYTES = 64
    }
}
