package app.msgr.core.backup

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.HexFormat
import java.util.Random

/** The recovery key and its derivations against the MSGR-9.1-SERVER contract vector (MSGR-9.2-ANDROID). */
class RecoveryKeyTest {
    private val hex = HexFormat.of()
    private val vectorBytes = ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() }

    @Test
    fun `a generated key is 64 characters of the alphabet and two generations differ`() {
        val first = RecoveryKey.generate()
        val second = RecoveryKey.generate()

        assertEquals(RecoveryKey.KEY_CHARS, first.text.length, "length of ${first.text.length}")
        assertTrue(first.text.all { it in RecoveryKey.ALPHABET }, "characters outside the alphabet in a generated key")
        assertEquals(16, first.groups.size, "groups ${first.groups.size}")
        assertTrue(first.groups.all { it.length == 4 }, "group lengths ${first.groups.map { it.length }}")
        assertNotEquals(first, second, "two generations produced the same key")
        assertNotEquals(first.text, second.text, "two generations produced the same text")
    }

    @Test
    fun `the vector bytes encode to the vector key, and the key decodes back`() {
        val key = RecoveryKey.fromBytes(vectorBytes)

        assertEquals(VECTOR_KEY, key.display, "display ${key.display}")
        assertArrayEquals(vectorBytes, RecoveryKey.parse(VECTOR_KEY)?.bytes(), "the vector key decoded differently")
    }

    @Test
    fun `the vector key typed in uppercase with stray spaces derives exactly the vector's keys`() {
        val typed = "  " + VECTOR_KEY.uppercase().replace(" ", "").chunked(3).joinToString("  ") + " "
        val keys = checkNotNull(RecoveryKey.parse(typed)) { "the typed vector key did not parse" }.derive()

        assertEquals(VECTOR_BACKUP_ID, hex.formatHex(keys.backupId), "backupId")
        assertEquals(VECTOR_AUTH_PUBLIC, hex.formatHex(keys.authPublicKey), "auth public key")
        assertEquals(VECTOR_ARCHIVE_KEY, hex.formatHex(keys.archiveKey), "archiveKey")
    }

    @Test
    fun `derive is deterministic and one changed character changes every derived key`() {
        val key = RecoveryKey.generate(Random(SEED))
        val again = checkNotNull(RecoveryKey.parse(key.display)).derive()
        val keys = key.derive()
        val first = key.text.first()
        val swapped = RecoveryKey.ALPHABET.first { it != first }
        val changed = checkNotNull(RecoveryKey.parse(swapped + key.text.drop(1))).derive()

        assertArrayEquals(keys.backupId, again.backupId, "backupId is not deterministic")
        assertArrayEquals(keys.authPublicKey, again.authPublicKey, "auth public key is not deterministic")
        assertArrayEquals(keys.archiveKey, again.archiveKey, "archiveKey is not deterministic")
        assertFalse(keys.backupId.contentEquals(changed.backupId), "one character left backupId unchanged")
        assertFalse(keys.authPublicKey.contentEquals(changed.authPublicKey), "one character left the auth key as is")
        assertFalse(keys.archiveKey.contentEquals(changed.archiveKey), "one character left archiveKey unchanged")
    }

    @Test
    fun `input outside the alphabet or of the wrong length does not parse`() {
        assertNull(RecoveryKey.parse(VECTOR_KEY.replaceFirst('a', 'l')), "l is not in the alphabet")
        assertNull(RecoveryKey.parse(VECTOR_KEY.replaceFirst('a', '0')), "0 is not in the alphabet")
        assertNull(RecoveryKey.parse(VECTOR_KEY.dropLast(1)), "63 characters parsed")
        assertNull(RecoveryKey.parse(VECTOR_KEY + "a"), "65 characters parsed")
        assertFalse(RecoveryKey.isKeyChar('1'), "1 is a key character")
        assertTrue(RecoveryKey.isKeyChar('Z'), "an uppercase key character was refused")
    }

    @Test
    fun `media keys differ per attachment and are HKDF over archiveKey`() {
        val keys = RecoveryKey.fromBytes(vectorBytes).derive()

        val one = keys.mediaKey("att-1")
        val two = keys.mediaKey("att-2")

        assertEquals(BackupKeys.KEY_BYTES, one.size, "media key size ${one.size}")
        assertFalse(one.contentEquals(two), "two attachments share a media key")
        assertArrayEquals(one, keys.mediaKey("att-1"), "a media key is not deterministic")
        assertFalse(one.contentEquals(keys.archiveKey), "a media key equals archiveKey")
    }

    @Test
    fun `neither the key nor the derived keys print their bytes`() {
        val key = RecoveryKey.fromBytes(vectorBytes)

        assertFalse(key.toString().contains(key.text), "RecoveryKey.toString leaks the key: $key")
        assertFalse(key.derive().toString().contains(VECTOR_ARCHIVE_KEY), "BackupKeys.toString leaks archiveKey")
    }

    private companion object {
        const val SEED = 92L
        const val VECTOR_KEY =
            "aaas ea2e awda qcaj bifs 2diq b6ib cesv cskt nf22 depb yha7 d2ru aijc enuc kjth"
        const val VECTOR_BACKUP_ID = "1d35735be65c4f316e4f126dfde2c761"
        const val VECTOR_AUTH_PUBLIC = "05c08c48368553212556fefa28c5fbf52b47d7c2a6f90fe80c55a1dd1699a5d206"
        const val VECTOR_ARCHIVE_KEY = "3e052c884616801865e10b43e26b18f2c32d3c4ee3fa1ef2b6a5b36de2089d7d"
    }
}
