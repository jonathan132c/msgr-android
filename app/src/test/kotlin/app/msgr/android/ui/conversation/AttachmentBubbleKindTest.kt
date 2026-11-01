package app.msgr.android.ui.conversation

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.StoredAttachment
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * MSGR-5.14-ANDROID AC2 + AC3: how a received attachment is presented. Before this ticket image/gif fell through to the
 * still-photo branch (pointer.isImage); now a downloaded GIF gets the animated GIF component, and a GIF whose bytes
 * do not decode gets the generic file presentation without throwing. The platform decoder is not on the JVM, so the
 * decode step runs [GifDecoding.load] — the same function the bubble's loader calls — over the JDK's own GIF decoder
 * (javax.imageio), which, like ImageDecoder, throws or returns nothing on malformed input.
 */
class AttachmentBubbleKindTest {
    private fun attachment(
        contentType: String,
        state: AttachmentState = AttachmentState.Ready,
        size: Long = 2_048,
    ) = StoredAttachment(
        index = 0,
        pointer =
        AttachmentPointer(
            attachmentId = "att-1",
            key = ByteArray(32) { 1 },
            nonce = ByteArray(12) { 2 },
            digest = ByteArray(32) { 3 },
            size = size,
            contentType = contentType,
        ),
        state = state,
    )

    /**
     * The JDK's GIF decoder (javax.imageio.ImageIO.read), standing in for ImageDecoder: null or a throw on bytes it
     * cannot read. Reached by reflection because the unit tests compile against android.jar, which has no
     * javax.imageio; the JVM that runs them does.
     */
    private val jdkDecoder: (ByteArray) -> Any? = { bytes ->
        val read = Class.forName("javax.imageio.ImageIO").getMethod("read", InputStream::class.java)
        read.invoke(null, ByteArrayInputStream(bytes))
    }

    /** A complete, valid 1x1 GIF89a (header, logical screen, palette, graphic control, image, trailer). */
    private fun validGif(): ByteArray = VALID_GIF_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `a downloaded image gif is the animated GIF component, not the still photo or the file row`() {
        val kind = AttachmentBubbleKind.of(attachment("image/gif"))

        assertEquals(AttachmentBubbleKind.AnimatedGif, kind, "image/gif, Ready")
    }

    @Test
    fun `photos stay photos and other files stay files`() {
        assertEquals(AttachmentBubbleKind.Photo, AttachmentBubbleKind.of(attachment("image/jpeg")), "image/jpeg")
        assertEquals(AttachmentBubbleKind.Photo, AttachmentBubbleKind.of(attachment("image/png")), "image/png")
        assertEquals(AttachmentBubbleKind.File, AttachmentBubbleKind.of(attachment("application/pdf")), "pdf")
    }

    @Test
    fun `a GIF over the in-memory playback cap is shown as a still photo, never decoded whole`() {
        val over = attachment("image/gif", size = AttachmentPointer.MAX_GIF_BYTES + 1)
        val at = attachment("image/gif", size = AttachmentPointer.MAX_GIF_BYTES)

        assertEquals(AttachmentBubbleKind.Photo, AttachmentBubbleKind.of(over), "image/gif one byte over the cap")
        assertEquals(AttachmentBubbleKind.AnimatedGif, AttachmentBubbleKind.of(at), "image/gif at the cap")
    }

    /** A download failure keeps its own note: it is not the decode fallback of AC3. */
    @Test
    fun `a GIF whose download failed or is still running keeps the existing notes`() {
        val failed = AttachmentBubbleKind.of(attachment("image/gif", AttachmentState.Failed))
        val pending = AttachmentBubbleKind.of(attachment("image/gif", AttachmentState.Pending))

        assertEquals(AttachmentBubbleKind.Failed, failed, "image/gif, Failed")
        assertEquals(AttachmentBubbleKind.Pending, pending, "image/gif, Pending")
    }

    @Test
    fun `a decodable GIF plays`() {
        assertTrue(jdkDecoder(validGif()) != null, "the stand-in decoder reads the valid GIF")
        val load = GifDecoding.load(validGif(), jdkDecoder)

        assertTrue(load is GifLoad.Playing, "load of a valid GIF: $load")
        assertEquals(AttachmentBubbleKind.AnimatedGif, AttachmentBubbleKind.shownAs(load), "shown as")
    }

    @Test
    fun `malformed bytes declared image gif fall back to the generic file presentation without throwing`() {
        val valid = validGif()
        val malformed =
            mapOf(
                "a GIF89a header then garbage" to "GIF89a".toByteArray() + ByteArray(64) { 0xFF.toByte() },
                "a GIF truncated after its header" to valid.copyOf(13),
                "a GIF87a header only" to "GIF87a".toByteArray(),
                "zero bytes" to ByteArray(0),
                "a JPEG head declared image/gif" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0),
            )
        assertEquals(AttachmentBubbleKind.AnimatedGif, AttachmentBubbleKind.of(attachment("image/gif")), "dispatch")

        malformed.forEach { (name, bytes) ->
            val load = assertDoesNotThrow<GifLoad<Any>>({ GifDecoding.load(bytes, jdkDecoder) }, name)
            assertEquals(GifLoad.Fallback, load, "load of $name")
            assertEquals(AttachmentBubbleKind.File, AttachmentBubbleKind.shownAs(load), "$name shown as")
        }
    }

    @Test
    fun `a decoder that throws, runs out of memory or returns nothing falls back, and missing bytes never decode`() {
        val gif = "GIF89a".toByteArray() + ByteArray(16)
        var calls = 0
        val throwing: (ByteArray) -> String? = {
            calls++
            error("bad frame")
        }
        val outOfMemory: (ByteArray) -> String? = { throw OutOfMemoryError("heap") }

        assertEquals(GifLoad.Fallback, assertDoesNotThrow<GifLoad<String>> { GifDecoding.load(gif, throwing) }, "throw")
        assertEquals(GifLoad.Fallback, GifDecoding.load(gif, outOfMemory), "out of memory")
        assertEquals(GifLoad.Fallback, GifDecoding.load(gif) { null }, "null")
        assertEquals(GifLoad.Fallback, GifDecoding.load(null, throwing), "unreadable bytes")
        assertEquals(GifLoad.Fallback, GifDecoding.load("%PDF".toByteArray(), throwing), "not a GIF")
        assertEquals(1, calls, "decoder calls: only the GIF-signed bytes reach the decoder")
        assertEquals(null, AttachmentBubbleKind.shownAs(GifLoad.Loading), "while loading")
    }

    private companion object {
        /** The classic 43-byte transparent 1x1 GIF89a. */
        const val VALID_GIF_HEX =
            "47494638396101000100" + "800000" + "000000ffffff" + "21f90401000000" + "00" +
                "2c000000000100010000" + "0202440100" + "3b"
    }
}
