package app.msgr.core.attachments

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Random
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher

/**
 * MSGR-5.4-ANDROID AC1: the chunked-AEAD contract shared with iOS. Real javax.crypto throughout; the contract vector
 * pins the bytes, and the counting cipher factory proves a wrong digest is refused before any decryption begins.
 */
class AttachmentCipherTest {
    private val cipher = AttachmentCipher()
    private val key = ByteArray(32) { (it * 7).toByte() }
    private val nonce = ByteArray(12) { (it * 13).toByte() }

    private class Sealed(
        val bytes: ByteArray,
        val digest: ByteArray,
    )

    private fun seal(
        plaintext: ByteArray,
        k: ByteArray = key,
        n: ByteArray = nonce,
    ): Sealed {
        val out = ByteArrayOutputStream()
        val result = cipher.encrypt(ByteArrayInputStream(plaintext), out, k, n)
        val bytes = out.toByteArray()
        assertEquals(bytes.size.toLong(), result.ciphertextLength, "reported ciphertext length")
        assertEquals(plaintext.size.toLong(), result.plaintextLength, "reported plaintext length")
        assertArrayEquals(sha256(bytes), result.digest, "reported digest is not the SHA-256 of the output")
        return Sealed(bytes, result.digest)
    }

    private fun open(
        ciphertext: ByteArray,
        digest: ByteArray = sha256(ciphertext),
        with: AttachmentCipher = cipher,
    ): Pair<AttachmentDecryptResult, ByteArray> {
        val out = ByteArrayOutputStream()
        val length = ciphertext.size.toLong()
        val result = with.decrypt(length, { ByteArrayInputStream(ciphertext) }, out, key, nonce, digest)
        return result to out.toByteArray()
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun random(size: Int): ByteArray = ByteArray(size).also { Random(SEED).nextBytes(it) }

    @Test
    fun `5 MiB of random plaintext round-trips byte-identically`() {
        val plaintext = random(FIVE_MIB)
        val sealed = seal(plaintext)

        assertEquals(FIVE_MIB + 5 * 16, sealed.bytes.size, "five full chunks, five tags")
        val (result, opened) = open(sealed.bytes, sealed.digest)

        assertEquals(AttachmentDecryptResult.Decrypted(FIVE_MIB.toLong()), result, "decrypt result")
        assertArrayEquals(plaintext, opened, "round trip differs")
    }

    @Test
    fun `no 64-byte window of the plaintext appears anywhere in the ciphertext`() {
        val plaintext = random(FIVE_MIB)
        val ciphertext = seal(plaintext).bytes
        // Every plaintext window's rolling hash, sorted; each ciphertext window is looked up, and any hash hit is
        // confirmed byte for byte, so the check is exact rather than probabilistic.
        val windows = rollingHashes(plaintext).also { it.sort() }
        var position = 0
        var hash = 0L
        for (i in 0 until WINDOW) hash = hash * BASE + (ciphertext[i].toLong() and 0xFF)
        val top = pow(BASE, WINDOW - 1)
        val found = mutableListOf<Int>()
        while (true) {
            if (windows.binarySearch(hash) >= 0 && plaintext.containsWindow(ciphertext, position)) found += position
            if (position + WINDOW >= ciphertext.size) break
            hash = (hash - (ciphertext[position].toLong() and 0xFF) * top) * BASE +
                (ciphertext[position + WINDOW].toLong() and 0xFF)
            position++
        }

        assertTrue(found.isEmpty(), "plaintext windows found in the ciphertext at offsets ${found.take(5)}")
    }

    @Test
    fun `flipping one ciphertext byte fails with AEADBadTagException`() {
        val sealed = seal(random(FIVE_MIB)).bytes
        val tampered = sealed.copyOf().also { it[FIVE_MIB / 2] = (it[FIVE_MIB / 2].toInt() xor 1).toByte() }

        // The digest is recomputed over the tampered bytes, so the AEAD tag is what has to catch it.
        assertThrows<AEADBadTagException> { open(tampered) }
    }

    @Test
    fun `swapping two chunks fails, because each chunk's nonce and AAD carry its index`() {
        val sealed = seal(random(FIVE_MIB)).bytes
        val chunk = AttachmentCipher.CHUNK_SIZE + AttachmentCipher.TAG_BYTES
        val swapped = sealed.copyOf()
        System.arraycopy(sealed, 2 * chunk, swapped, chunk, chunk)
        System.arraycopy(sealed, chunk, swapped, 2 * chunk, chunk)

        assertTrue(!swapped.contentEquals(sealed), "the swap changed nothing")
        assertThrows<AEADBadTagException> { open(swapped) }
    }

    @Test
    fun `dropping the final chunk fails, because the new last chunk was not sealed as final`() {
        val sealed = seal(random(FIVE_MIB)).bytes
        val chunk = AttachmentCipher.CHUNK_SIZE + AttachmentCipher.TAG_BYTES
        val dropped = sealed.copyOf(sealed.size - chunk)

        assertThrows<AEADBadTagException> { open(dropped) }
    }

    @Test
    fun `the contract vector reproduces its length and SHA-256`() {
        val plaintext = ByteArray(VECTOR_PLAINTEXT) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()

        val result =
            cipher.encrypt(ByteArrayInputStream(plaintext), out, ByteArray(32) { 0x44 }, ByteArray(12) { 0x55 })

        assertEquals(VECTOR_CIPHERTEXT, out.size().toLong(), "vector output length")
        assertEquals(VECTOR_CIPHERTEXT, result.ciphertextLength, "reported vector length")
        assertEquals(VECTOR_SHA256, sha256(out.toByteArray()).toHex(), "vector SHA-256")
        assertEquals(VECTOR_SHA256, result.digest.toHex(), "reported vector digest")
        assertEquals(VECTOR_CIPHERTEXT, AttachmentCipher.ciphertextLength(VECTOR_PLAINTEXT.toLong()), "length rule")
    }

    @Test
    fun `a wrong digest is refused before any decryption begins`() {
        val sealed = seal(random(ONE_MIB + 10))
        var ciphers = 0
        val counting =
            AttachmentCipher {
                ciphers++
                Cipher.getInstance("AES/GCM/NoPadding")
            }
        val wrong = sealed.digest.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }

        val (result, written) = open(sealed.bytes, wrong, counting)

        assertEquals(AttachmentDecryptResult.DigestMismatch, result, "result for a wrong digest")
        assertEquals(0, written.size, "bytes written before the digest was refused")
        assertEquals(0, ciphers, "Cipher instances created for a refused digest")

        val (good, opened) = open(sealed.bytes, sealed.digest, counting)
        assertEquals(AttachmentDecryptResult.Decrypted(ONE_MIB + 10L), good, "the right digest then opens it")
        assertEquals(ONE_MIB + 10, opened.size, "plaintext bytes")
        assertEquals(1, ciphers, "one Cipher for the decrypting pass")
    }

    @Test
    fun `an empty input is one empty final chunk of 16 bytes`() {
        val sealed = seal(ByteArray(0))

        assertEquals(16, sealed.bytes.size, "empty input's ciphertext")
        val (result, opened) = open(sealed.bytes, sealed.digest)
        assertEquals(AttachmentDecryptResult.Decrypted(0), result, "empty round trip")
        assertEquals(0, opened.size, "empty plaintext")
    }

    @Test
    fun `an exact multiple of 1 MiB ends on a full final chunk with no trailing empty chunk`() {
        val plaintext = random(2 * ONE_MIB)
        val sealed = seal(plaintext)

        assertEquals(2 * (ONE_MIB + 16), sealed.bytes.size, "two chunks only")
        assertEquals(2L * (ONE_MIB + 16), AttachmentCipher.ciphertextLength(2L * ONE_MIB), "length rule")
        assertArrayEquals(plaintext, open(sealed.bytes, sealed.digest).second, "round trip")
    }

    @Test
    fun `a ciphertext whose last chunk is shorter than a tag is Malformed and nothing is written`() {
        val sealed = seal(random(ONE_MIB + 100)).bytes
        val truncated = sealed.copyOf(ONE_MIB + 16 + 10)

        val (result, written) = open(truncated)

        assertEquals(AttachmentDecryptResult.Malformed, result, "a 10-byte last chunk")
        assertEquals(0, written.size, "bytes written")
        assertEquals(AttachmentDecryptResult.Malformed, open(ByteArray(0)).first, "an empty ciphertext")
    }

    @Test
    fun `a ciphertext shorter than its declared length is Malformed`() {
        val sealed = seal(random(1_000))
        val out = ByteArrayOutputStream()

        val result =
            cipher.decrypt(
                sealed.bytes.size + 5L,
                { ByteArrayInputStream(sealed.bytes) },
                out,
                key,
                nonce,
                sealed.digest,
            )

        assertEquals(AttachmentDecryptResult.Malformed, result, "declared length 5 bytes longer than the stream")
    }

    @Test
    fun `chunk nonces XOR the index into the last four bytes and the AAD marks only the final chunk`() {
        val base = ByteArray(12) { 0x55 }

        assertEquals("555555555555555555555555", AttachmentCipher.chunkNonce(base, 0).toHex(), "nonce 0")
        assertEquals("555555555555555555555554", AttachmentCipher.chunkNonce(base, 1).toHex(), "nonce 1")
        assertEquals("555555555555555555555455", AttachmentCipher.chunkNonce(base, 256).toHex(), "nonce 256")
        assertEquals("0000000200", AttachmentCipher.aad(2, final = false).toHex(), "aad 2, not final")
        assertEquals("0000000301", AttachmentCipher.aad(3, final = true).toHex(), "aad 3, final")
        assertEquals("555555555555555555555555", base.toHex(), "the base nonce was modified")
    }

    @Test
    fun `fresh keys and nonces are the contract's sizes and never repeat`() {
        val keys = List(4) { AttachmentCipher.newKey().toHex() }
        val nonces = List(4) { AttachmentCipher.newNonce().toHex() }

        assertTrue(keys.all { it.length == 64 } && nonces.all { it.length == 24 }, "sizes: $keys / $nonces")
        assertEquals(4, keys.toSet().size, "a repeated key")
        assertEquals(4, nonces.toSet().size, "a repeated nonce")
    }

    private fun rollingHashes(bytes: ByteArray): LongArray {
        val out = LongArray(bytes.size - WINDOW + 1)
        val top = pow(BASE, WINDOW - 1)
        var hash = 0L
        for (i in 0 until WINDOW) hash = hash * BASE + (bytes[i].toLong() and 0xFF)
        out[0] = hash
        for (i in 1 until out.size) {
            hash = (hash - (bytes[i - 1].toLong() and 0xFF) * top) * BASE + (bytes[i + WINDOW - 1].toLong() and 0xFF)
            out[i] = hash
        }
        return out
    }

    /** True when some 64-byte window of this plaintext equals [other] at [at]. */
    private fun ByteArray.containsWindow(
        other: ByteArray,
        at: Int,
    ): Boolean {
        val needle = other.copyOfRange(at, at + WINDOW)
        return (0..size - WINDOW).any { start -> needle.indices.all { this[start + it] == needle[it] } }
    }

    private fun pow(
        base: Long,
        exponent: Int,
    ): Long = (0 until exponent).fold(1L) { acc, _ -> acc * base }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val SEED = 0x5EED_5A4EL
        const val ONE_MIB = 1_048_576
        const val FIVE_MIB = 5 * ONE_MIB
        const val WINDOW = 64
        const val BASE = 1_000_003L
        const val VECTOR_PLAINTEXT = 1_048_676
        const val VECTOR_CIPHERTEXT = 1_048_708L
        const val VECTOR_SHA256 = "2692b291c6c5b0079c360ea89925b29d1f16a6d56a636b93fd013b72dc0ddefa"
    }
}
