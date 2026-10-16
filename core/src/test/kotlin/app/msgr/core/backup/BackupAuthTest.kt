package app.msgr.core.backup

import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.ecc.ECPublicKey
import java.util.Base64

/** The backup request signature (MSGR-9.2-ANDROID) verified with libsignal, as msgr-server verifies it. */
class BackupAuthTest {
    private val keys = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() }).derive()
    private val auth = BackupAuth(keys) { PINNED_NOW }

    @Test
    fun `a signed request carries the three headers and a signature libsignal verifies over the canonical string`() {
        val body = """{"contentLength":4096}"""

        val request = auth.signed(HttpMethod.POST, "/backups/upload-url", body)

        val headers = request.headers
        assertEquals(Base64.getEncoder().encodeToString(keys.backupId), headers[BackupAuth.ID_HEADER], "X-Backup-Id")
        assertEquals(PINNED_NOW.toString(), headers[BackupAuth.TIMESTAMP_HEADER], "X-Backup-Timestamp")
        val signatureHeader = checkNotNull(headers[BackupAuth.SIGNATURE_HEADER]) { "no signature" }
        val signature = Base64.getDecoder().decode(signatureHeader)
        val canonical =
            "POST\n/v1/backups/upload-url\n$PINNED_NOW\n${sha256Hex(body.toByteArray())}".toByteArray(Charsets.UTF_8)
        val publicKey = ECPublicKey(keys.authPublicKey)
        assertEquals(64, signature.size, "signature length ${signature.size}")
        assertTrue(publicKey.verifySignature(canonical, signature), "the signature does not verify")
        assertFalse(request.authenticated, "a backup request asked for the device credential")
        assertNull(headers.keys.firstOrNull { it.equals("Authorization", ignoreCase = true) }, "Authorization header")
    }

    @Test
    fun `a body-less request hashes the empty body, and a different path does not verify`() {
        val request = auth.signed(HttpMethod.GET, "/backups/info")

        val signature = Base64.getDecoder().decode(request.headers.getValue(BackupAuth.SIGNATURE_HEADER))
        val publicKey = ECPublicKey(keys.authPublicKey)
        val signed = BackupAuth.canonical(HttpMethod.GET, "/v1/backups/info", PINNED_NOW.toString(), ByteArray(0))
        val other = BackupAuth.canonical(HttpMethod.GET, "/v1/backups", PINNED_NOW.toString(), ByteArray(0))

        assertTrue(publicKey.verifySignature(signed, signature), "GET /v1/backups/info did not verify")
        assertFalse(publicKey.verifySignature(other, signature), "a signature verified over another path")
        assertTrue(
            String(signed).endsWith(EMPTY_SHA256),
            "the empty body did not hash to SHA-256 of nothing: ${String(signed)}",
        )
    }

    @Test
    fun `registration is unsigned, names the backup id and carries the 33-byte public key`() {
        val request = auth.registration()

        assertEquals(HttpMethod.PUT, request.method, "method")
        assertEquals("/backups/auth", request.path, "path")
        assertEquals(setOf(BackupAuth.ID_HEADER), request.headers.keys, "headers ${request.headers.keys}")
        val publicKey = Base64.getEncoder().encodeToString(keys.authPublicKey)
        assertEquals("""{"publicKey":"$publicKey"}""", request.jsonBody, "body")
        assertEquals(33, keys.authPublicKey.size, "public key size")
        assertEquals(5, keys.authPublicKey.first().toInt(), "public key type byte")
        assertFalse(request.authenticated, "registration asked for the device credential")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PINNED_NOW = 1_760_000_000_000L
        const val EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    }
}
