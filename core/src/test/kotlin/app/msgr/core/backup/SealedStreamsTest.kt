package app.msgr.core.backup

import app.msgr.core.attachments.AttachmentCipher
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * The streaming sealer and opener (MSGR-11.28-ANDROID) against the chunked-AEAD contract: [SealingStream] writes byte
 * for byte what [AttachmentCipher.encrypt] writes (which docs/content-schema.md's vector pins, AttachmentCipherTest),
 * however the plaintext arrives, and [OpeningStream] serves the plaintext back only from chunks whose tag opened.
 */
class SealedStreamsTest {
    private val cipher = AttachmentCipher()
    private val key = ByteArray(AttachmentCipher.KEY_BYTES) { (it * 5 + 1).toByte() }
    private val nonce = ByteArray(AttachmentCipher.NONCE_BYTES) { (it + 40).toByte() }

    private fun plaintext(size: Int) = Random(size).nextBytes(size)

    /** The reference: the nonce, then [AttachmentCipher.encrypt]'s output. */
    private fun reference(plain: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        SealedObjects.seal(cipher, ByteArrayInputStream(plain), key, nonce, out)
        return out.toByteArray()
    }

    private fun streamed(
        plain: ByteArray,
        piece: Int,
    ): Pair<ByteArray, Long> {
        val out = ByteArrayOutputStream()
        val length =
            SealedObjects.sealingStream(cipher, key, nonce, out, BackupBuffers.Unaccounted).use { sealing ->
                var at = 0
                while (at < plain.size) {
                    val take = minOf(piece, plain.size - at)
                    if (take == 1) sealing.write(plain[at].toInt()) else sealing.write(plain, at, take)
                    at += take
                }
                sealing.finish()
            }
        return out.toByteArray() to length
    }

    private fun opened(
        sealed: ByteArray,
        piece: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val input = ByteArrayInputStream(sealed)
        SealedObjects.openingStream(cipher, sealed.size.toLong(), input, key, BackupBuffers.Unaccounted).use { plain ->
            val buffer = ByteArray(piece)
            while (true) {
                val read = plain.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `the streamed sealer writes the exact bytes of the contract's encrypt at every chunk boundary`() {
        SIZES.forEach { size ->
            val plain = plaintext(size)
            val expected = reference(plain)
            listOf(size.coerceAtLeast(1), ODD_PIECE).forEach { piece ->
                val (actual, length) = streamed(plain, piece)

                assertEquals(expected.size, actual.size, "sealed size of $size bytes in $piece-byte writes")
                assertArrayEquals(expected, actual, "sealed bytes of $size bytes in $piece-byte writes")
                assertEquals(actual.size.toLong(), length, "reported length of $size bytes")
            }
        }
    }

    @Test
    fun `single-byte writes seal the same bytes as one write`() {
        val plain = plaintext(SMALL)

        assertArrayEquals(reference(plain), streamed(plain, 1).first, "byte-at-a-time sealing")
    }

    @Test
    fun `the streamed opener returns every plaintext the contract sealed, read in any piece size`() {
        SIZES.forEach { size ->
            val plain = plaintext(size)
            val sealed = reference(plain)

            assertArrayEquals(plain, opened(sealed, ODD_PIECE), "opened $size bytes in $ODD_PIECE-byte reads")
            assertArrayEquals(plain, opened(sealed, AttachmentCipher.CHUNK_SIZE * 2), "opened $size bytes in big reads")
        }
    }

    @Test
    fun `a flipped byte in the final chunk, a truncation or another key fails authentication`() {
        val plain = plaintext(2 * AttachmentCipher.CHUNK_SIZE + SMALL)
        val sealed = reference(plain)
        val flipped = sealed.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() }
        val truncated = sealed.copyOf(sealed.size - 1)
        val dropped = sealed.copyOf(AttachmentCipher.NONCE_BYTES + AttachmentCipher.SEALED_CHUNK_SIZE)
        val other = ByteArray(AttachmentCipher.KEY_BYTES) { 9 }

        fun authentic(
            bytes: ByteArray,
            withKey: ByteArray = key,
        ) = SealedObjects.authenticate(
            cipher,
            bytes.size.toLong(),
            { ByteArrayInputStream(bytes) },
            withKey,
            BackupBuffers.Unaccounted,
        )

        assertTrue(authentic(sealed), "the intact object did not authenticate")
        assertFalse(authentic(flipped), "a flipped final-chunk byte authenticated")
        assertFalse(authentic(truncated), "a truncated object authenticated")
        assertFalse(authentic(dropped), "an object missing its final chunk authenticated")
        assertFalse(authentic(sealed, other), "the object authenticated under another key")
    }

    @Test
    fun `reading past a corrupt final chunk throws instead of serving its bytes`() {
        val plain = plaintext(AttachmentCipher.CHUNK_SIZE + SMALL)
        val sealed = reference(plain).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }

        val failure = assertThrows<UnopenableObjectException> { opened(sealed, ODD_PIECE) }

        assertTrue(failure.message.orEmpty().contains("chunk 1"), "failure ${failure.message}")
    }

    @Test
    fun `an unfinished sealer writes no final chunk and gives its buffers back on close`() {
        val buffers = BackupMemoryBudgetTest.CountingBuffers()
        val out = ByteArrayOutputStream()
        val plain = plaintext(AttachmentCipher.CHUNK_SIZE + SMALL)

        SealedObjects.sealingStream(cipher, key, nonce, out, buffers).use { it.write(plain) }

        val written = out.toByteArray()
        assertEquals(AttachmentCipher.NONCE_BYTES + AttachmentCipher.SEALED_CHUNK_SIZE, written.size, "written bytes")
        assertFalse(
            SealedObjects.authenticate(
                cipher,
                written.size.toLong(),
                { ByteArrayInputStream(written) },
                key,
                buffers,
            ),
            "an unfinished object authenticated",
        )
        assertEquals(0L, buffers.liveBytes, "buffers still live after close")
        assertEquals(
            (AttachmentCipher.CHUNK_SIZE + AttachmentCipher.SEALED_CHUNK_SIZE).toLong(),
            buffers.peakBytes,
            "peak buffers",
        )
    }

    private companion object {
        const val SMALL = 777
        const val ODD_PIECE = 7_777
        val SIZES =
            listOf(
                0,
                1,
                SMALL,
                AttachmentCipher.CHUNK_SIZE - 1,
                AttachmentCipher.CHUNK_SIZE,
                AttachmentCipher.CHUNK_SIZE + 1,
                2 * AttachmentCipher.CHUNK_SIZE,
                2 * AttachmentCipher.CHUNK_SIZE + SMALL,
            )
    }
}
