package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.AttachmentDecryptResult
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest

/**
 * The one shape every uploaded backup object has (MSGR-9.2-ANDROID): the 12-byte base nonce, then the chunked-AEAD
 * ciphertext ([AttachmentCipher], unchanged) — the archive under archiveKey, a paid-tier media copy under its media
 * key. A backup object has no pointer digest, so [open] hashes the object itself and lets every chunk's GCM tag be the
 * check: a flipped bit, a dropped or reordered chunk, a truncation or another key all fail before [open] says true.
 */
internal object SealedObjects {
    private const val SHA_256 = "SHA-256"
    private const val BUFFER = 64 * 1024

    /** Writes [nonce] then [plaintext] sealed under [key] to [output]; returns the object's length. */
    fun seal(
        cipher: AttachmentCipher,
        plaintext: InputStream,
        key: ByteArray,
        nonce: ByteArray,
        output: OutputStream,
    ): Long {
        output.write(nonce)
        return nonce.size + cipher.encrypt(plaintext, output, key, nonce).ciphertextLength
    }

    /**
     * Opens an object of [length] bytes ([open] reads it from the start) under [key] into [output] (not closed). False
     * when it does not open; [output] may then hold earlier chunks, so the caller discards it.
     */
    // detekt ReturnCount: too short, a missing nonce, and a refusal each end early.
    @Suppress("ReturnCount")
    fun open(
        cipher: AttachmentCipher,
        length: Long,
        open: () -> InputStream,
        key: ByteArray,
        output: OutputStream,
    ): Boolean {
        val nonceBytes = AttachmentCipher.NONCE_BYTES
        if (length <= nonceBytes) return false
        return try {
            val nonce = ByteArray(nonceBytes)
            val digest = MessageDigest.getInstance(SHA_256)
            open().use { input ->
                if (!readFully(input, nonce)) return false
                hashRest(input, digest)
            }
            val ciphertext = { open().also { skipFully(it, nonceBytes.toLong()) } }
            val result = cipher.decrypt(length - nonceBytes, ciphertext, output, key, nonce, digest.digest())
            result is AttachmentDecryptResult.Decrypted
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IOException) {
            false
        }
    }

    /** Feeds the rest of [input] into [digest]: the ciphertext's own hash, the digest the cipher then checks. */
    private fun hashRest(
        input: InputStream,
        digest: MessageDigest,
    ) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }

    private fun readFully(
        input: InputStream,
        target: ByteArray,
    ): Boolean {
        var filled = 0
        while (filled < target.size) {
            val read = input.read(target, filled, target.size - filled)
            if (read < 0) return false
            filled += read
        }
        return true
    }

    private fun skipFully(
        input: InputStream,
        count: Long,
    ) {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (input.read() < 0) throw IOException("object ended inside its nonce")
                left--
            }
        }
    }
}
