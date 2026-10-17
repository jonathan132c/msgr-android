package app.msgr.core.attachments

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** What [AttachmentCipher.encrypt] wrote: the plaintext length, the ciphertext length and the ciphertext's SHA-256. */
class EncryptedAttachment(
    val plaintextLength: Long,
    val ciphertextLength: Long,
    val digest: ByteArray,
) {
    /** Lengths only; the digest is part of the pointer, which never reaches a log. */
    override fun toString(): String = "EncryptedAttachment(plaintext=$plaintextLength, ciphertext=$ciphertextLength)"
}

/** Outcome of [AttachmentCipher.decrypt]; a tag failure is NOT one of these — it throws AEADBadTagException. */
sealed interface AttachmentDecryptResult {
    /** Every chunk opened; [plaintextLength] bytes were written. */
    data class Decrypted(
        val plaintextLength: Long,
    ) : AttachmentDecryptResult

    /** The ciphertext's SHA-256 is not the pointer's digest. Nothing was decrypted and nothing was written. */
    data object DigestMismatch : AttachmentDecryptResult

    /** The ciphertext's length cannot be a chunked-AEAD output (or it is shorter than it said). Nothing was written. */
    data object Malformed : AttachmentDecryptResult
}

/**
 * The attachment encryption (MSGR-5.4-ANDROID): the chunked-AEAD contract shared byte for byte with iOS
 * (MSGR-5.5-IOS) and with the backup tickets (MSGR-9.2-ANDROID, MSGR-9.3-IOS); docs/content-schema.md states it.
 *
 * - AES-256-GCM (javax.crypto "AES/GCM/NoPadding", 128-bit tag) over plaintext chunks of [CHUNK_SIZE] (1 MiB); the
 *   last chunk may be shorter, and an empty input is ONE empty final chunk. A plaintext that is an exact multiple of
 *   1 MiB ends on a full final chunk — there is no trailing empty chunk.
 * - Chunk i (from 0) uses the 12-byte base nonce with its last 4 bytes XORed with i as a big-endian uint32, so no two
 *   chunks share a nonce.
 * - AAD = i as a big-endian uint32 followed by 0x01 on the final chunk and 0x00 otherwise, so reordering, dropping or
 *   truncating chunks fails to open.
 * - Output: each chunk's ciphertext followed by its 16-byte tag, concatenated. The pointer's digest is the SHA-256 of
 *   that whole output, checked BEFORE anything is decrypted.
 *
 * The key and base nonce are fresh per attachment ([newKey], [newNonce]) and only ever travel inside the
 * Signal-encrypted content document. Streams in and out, so a 100 MiB file never sits in memory. Pure JVM so the
 * contract vector is a unit test. [cipherFactory] is a test seam: it is called once per pass, right before the first
 * Cipher.init, so a test can prove a digest mismatch never reaches one.
 */
class AttachmentCipher internal constructor(
    private val cipherFactory: () -> Cipher,
) {
    constructor() : this({ Cipher.getInstance(TRANSFORMATION) })

    /**
     * Encrypts all of [input] into [output] under [key] (32 bytes) and base [nonce] (12 bytes). Neither stream is
     * closed. Throws IOException when either stream fails.
     */
    fun encrypt(
        input: InputStream,
        output: OutputStream,
        key: ByteArray,
        nonce: ByteArray,
    ): EncryptedAttachment {
        checkKey(key, nonce)
        val cipher = cipherFactory()
        val digest = MessageDigest.getInstance(DIGEST)
        var index = 0L
        var plaintext = 0L
        var ciphertext = 0L
        var current = readChunk(input)
        while (true) {
            // A short chunk means the input ended; a full one is final only when nothing follows it.
            val next = if (current.size == CHUNK_SIZE) readChunk(input) else EMPTY
            val final = next.isEmpty()
            val sealed = ByteArray(current.size + TAG_BYTES)
            sealChunk(cipher, key, nonce, index, final, current, current.size, sealed)
            output.write(sealed)
            digest.update(sealed)
            plaintext += current.size
            ciphertext += sealed.size
            if (final) break
            current = next
            index++
        }
        return EncryptedAttachment(plaintext, ciphertext, digest.digest())
    }

    /**
     * Opens a ciphertext of [ciphertextLength] bytes into [output] in two passes over [open]: the first hashes it and
     * refuses a digest other than [expectedDigest] ([AttachmentDecryptResult.DigestMismatch]) before any Cipher
     * exists; the second decrypts chunk by chunk, knowing from the length which chunk is final. A tag failure (a
     * flipped byte, swapped or dropped chunks) throws javax.crypto.AEADBadTagException; [output] may then hold the
     * chunks before it, so the caller deletes it. [output] is not closed.
     */
    // detekt ReturnCount: three guard clauses, each a typed refusal before anything is decrypted. LongParameterList:
    // the key, nonce and digest are the contract's three inputs; bundling them would hide which is which.
    @Suppress("ReturnCount", "LongParameterList")
    fun decrypt(
        ciphertextLength: Long,
        open: () -> InputStream,
        output: OutputStream,
        key: ByteArray,
        nonce: ByteArray,
        expectedDigest: ByteArray,
    ): AttachmentDecryptResult {
        checkKey(key, nonce)
        val chunks = chunkCount(ciphertextLength) ?: return AttachmentDecryptResult.Malformed
        val actual = open().use { sha256(it) }
        if (actual.length != ciphertextLength) return AttachmentDecryptResult.Malformed
        if (!MessageDigest.isEqual(actual.digest, expectedDigest)) return AttachmentDecryptResult.DigestMismatch
        val cipher = cipherFactory()
        var written = 0L
        open().use { input ->
            for (index in 0 until chunks) {
                val final = index == chunks - 1
                val size = if (final) ciphertextLength - index * SEALED_CHUNK_SIZE else SEALED_CHUNK_SIZE.toLong()
                val sealed = ByteArray(size.toInt())
                if (!readFully(input, sealed)) return AttachmentDecryptResult.Malformed
                val plain = ByteArray(sealed.size - TAG_BYTES)
                val opened = openChunk(cipher, key, nonce, index, final, sealed, sealed.size, plain)
                output.write(plain, 0, opened)
                written += opened
            }
        }
        return AttachmentDecryptResult.Decrypted(written)
    }

    /** A fresh javax Cipher from the seam, for a caller that runs the per-chunk steps itself (the backup streams). */
    internal fun newChunkCipher(): Cipher = cipherFactory()

    private class Hashed(
        val length: Long,
        val digest: ByteArray,
    )

    private fun sha256(input: InputStream): Hashed {
        val digest = MessageDigest.getInstance(DIGEST)
        val buffer = ByteArray(BUFFER)
        var length = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            length += read
        }
        return Hashed(length, digest.digest())
    }

    /** The contract's sizes and the fresh per-attachment secrets. */
    // detekt TooManyFunctions: the contract's small per-chunk steps live together so no caller re-implements one.
    @Suppress("TooManyFunctions")
    companion object {
        /** Plaintext bytes per chunk: 1 MiB. */
        const val CHUNK_SIZE = 1_048_576

        /** GCM tag bytes after each chunk. */
        const val TAG_BYTES = 16

        /** AES-256 key bytes. */
        const val KEY_BYTES = 32

        /** GCM base nonce bytes. */
        const val NONCE_BYTES = 12

        /** SHA-256 digest bytes. */
        const val DIGEST_BYTES = 32

        /** One full chunk as sealed: [CHUNK_SIZE] bytes of ciphertext then its tag. */
        internal const val SEALED_CHUNK_SIZE = CHUNK_SIZE + TAG_BYTES
        private const val TAG_BITS = TAG_BYTES * 8
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES = "AES"
        private const val DIGEST = "SHA-256"
        private const val BUFFER = 64 * 1024
        private const val COUNTER_BYTES = 4
        private const val FINAL: Byte = 1
        private const val NOT_FINAL: Byte = 0
        private const val UINT32_MASK = 0xFFFF_FFFFL
        private val EMPTY = ByteArray(0)
        private val random = SecureRandom()

        /** A fresh random 32-byte key for one attachment. */
        fun newKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

        /** A fresh random 12-byte base nonce for one attachment. */
        fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)

        /** The ciphertext length of a [plainSize]-byte plaintext: one 16-byte tag per chunk, at least one chunk. */
        fun ciphertextLength(plainSize: Long): Long {
            require(plainSize >= 0) { "negative plaintext size" }
            val chunks = maxOf(1L, (plainSize + CHUNK_SIZE - 1) / CHUNK_SIZE)
            return plainSize + TAG_BYTES * chunks
        }

        /**
         * How many chunks a [ciphertextLength]-byte ciphertext holds, or null when no plaintext encrypts to that length
         * (empty, or a last chunk shorter than its tag).
         */
        internal fun chunkCount(ciphertextLength: Long): Long? {
            if (ciphertextLength < TAG_BYTES) return null
            val chunks = (ciphertextLength + SEALED_CHUNK_SIZE - 1) / SEALED_CHUNK_SIZE
            val last = ciphertextLength - (chunks - 1) * SEALED_CHUNK_SIZE
            return if (last >= TAG_BYTES) chunks else null
        }

        /** The base nonce with its last 4 bytes XORed with [index] as a big-endian uint32. */
        internal fun chunkNonce(
            nonce: ByteArray,
            index: Long,
        ): ByteArray {
            val counter = ByteBuffer.allocate(COUNTER_BYTES).putInt((index and UINT32_MASK).toInt()).array()
            return nonce.copyOf().also { out ->
                for (i in 0 until COUNTER_BYTES) {
                    val at = NONCE_BYTES - COUNTER_BYTES + i
                    out[at] = (out[at].toInt() xor counter[i].toInt()).toByte()
                }
            }
        }

        /**
         * Seals chunk [index] — the first [length] bytes of [plain] — into [sealed] (at least [length] + [TAG_BYTES]
         * bytes) under [key] and base [nonce], with the final-chunk AAD flag when [final]; returns the bytes written.
         * The ONE per-chunk encryption step: [encrypt] and the streaming backup sealer both run it.
         */
        // detekt LongParameterList: the contract's per-chunk inputs (key, nonce, index, final flag) plus the buffers.
        @Suppress("LongParameterList")
        internal fun sealChunk(
            cipher: Cipher,
            key: ByteArray,
            nonce: ByteArray,
            index: Long,
            final: Boolean,
            plain: ByteArray,
            length: Int,
            sealed: ByteArray,
        ): Int {
            val spec = GCMParameterSpec(TAG_BITS, chunkNonce(nonce, index))
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, AES), spec)
            cipher.updateAAD(aad(index, final))
            return cipher.doFinal(plain, 0, length, sealed, 0)
        }

        /**
         * Opens chunk [index] — the first [length] bytes of [sealed], its tag last — into [plain] (at least
         * [length] - [TAG_BYTES] bytes); returns the bytes written. A tag failure throws AEADBadTagException. The ONE
         * per-chunk decryption step: [decrypt] and the streaming backup opener both run it.
         */
        // detekt LongParameterList: the contract's per-chunk inputs (key, nonce, index, final flag) plus the buffers.
        @Suppress("LongParameterList")
        internal fun openChunk(
            cipher: Cipher,
            key: ByteArray,
            nonce: ByteArray,
            index: Long,
            final: Boolean,
            sealed: ByteArray,
            length: Int,
            plain: ByteArray,
        ): Int {
            val spec = GCMParameterSpec(TAG_BITS, chunkNonce(nonce, index))
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, AES), spec)
            cipher.updateAAD(aad(index, final))
            return cipher.doFinal(sealed, 0, length, plain, 0)
        }

        /** [index] as a big-endian uint32, then 0x01 for the final chunk or 0x00. */
        internal fun aad(
            index: Long,
            final: Boolean,
        ): ByteArray = ByteBuffer
            .allocate(COUNTER_BYTES + 1)
            .putInt((index and UINT32_MASK).toInt())
            .put(if (final) FINAL else NOT_FINAL)
            .array()

        /** Requires a 32-byte key and a 12-byte base nonce. */
        internal fun checkKey(
            key: ByteArray,
            nonce: ByteArray,
        ) {
            require(key.size == KEY_BYTES) { "attachment key must be $KEY_BYTES bytes" }
            require(nonce.size == NONCE_BYTES) { "attachment nonce must be $NONCE_BYTES bytes" }
        }

        /** Up to one chunk of [input]: fewer bytes only at the end of the stream (Android 26 has no readNBytes). */
        private fun readChunk(input: InputStream): ByteArray {
            val buffer = ByteArray(CHUNK_SIZE)
            var filled = 0
            while (filled < CHUNK_SIZE) {
                val read = input.read(buffer, filled, CHUNK_SIZE - filled)
                if (read < 0) break
                filled += read
            }
            return if (filled == CHUNK_SIZE) buffer else buffer.copyOf(filled)
        }

        /** Fills [target] from [input]; false when the stream ended first. */
        @Throws(IOException::class)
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
    }
}
