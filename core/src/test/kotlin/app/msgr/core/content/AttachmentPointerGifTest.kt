package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-5.14-ANDROID: which pointers play as an animated GIF. A GIF is still an image, so every photo rule (previews,
 * view-once, the viewer) keeps applying; one over the in-memory playback cap is a still photo. The type travels in the
 * existing contentType field of the encrypted document — no schema change — so a GIF pointer round-trips unchanged.
 */
class AttachmentPointerGifTest {
    private fun pointer(
        contentType: String,
        size: Long = 2_048,
    ) = AttachmentPointer(
        attachmentId = "att-1",
        key = ByteArray(32) { 1 },
        nonce = ByteArray(12) { 2 },
        digest = ByteArray(32) { 3 },
        size = size,
        contentType = contentType,
    )

    @Test
    fun `image gif is a GIF and an image, other types are not GIFs`() {
        val cases =
            mapOf(
                "image/gif" to true,
                "IMAGE/GIF" to true,
                "image/jpeg" to false,
                "image/webp" to false,
                "application/gif" to false,
                "image/gifx" to false,
            )

        cases.forEach { (type, gif) -> assertEquals(gif, pointer(type).isGif, "isGif of $type") }
        assertEquals(true, pointer("image/gif").isImage, "a GIF is an image")
    }

    @Test
    fun `a GIF over 16 MiB is not played animated`() {
        assertEquals(true, pointer("image/gif", AttachmentPointer.MAX_GIF_BYTES).isGif, "at the cap")
        assertEquals(false, pointer("image/gif", AttachmentPointer.MAX_GIF_BYTES + 1).isGif, "one byte over")
        assertEquals(16L * 1024 * 1024, AttachmentPointer.MAX_GIF_BYTES, "cap")
    }

    @Test
    fun `a GIF pointer round-trips through the content document with its type intact`() {
        val sent = Content.Attachment(timestamp = 1_700_000_000_000L, attachments = listOf(pointer("image/gif")))

        val received = ContentCodec.decode(ContentCodec.encode(sent))

        check(received is Content.Attachment) { "decoded $received" }
        assertEquals(sent.attachments, received.attachments, "pointers after the round trip")
        assertEquals(true, received.attachments.single().isGif, "the received pointer is a GIF")
    }
}
