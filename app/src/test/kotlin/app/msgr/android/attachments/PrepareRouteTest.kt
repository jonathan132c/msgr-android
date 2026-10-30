package app.msgr.android.attachments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

/**
 * MSGR-5.14-ANDROID AC1 (send side): a picked GIF is sent unchanged as image/gif — before this ticket every image/\*
 * went through ImageSanitizer, which flattened a GIF into a still image/jpeg. The bytes decide, so a file labelled
 * image/gif that is really a JPEG still loses its metadata, and a GIF whose provider mislabels it still animates.
 */
class PrepareRouteTest {
    private fun route(
        contentType: String,
        head: ByteArray,
    ) = PrepareRoute.of(contentType, ImageSignature.of(ByteArrayInputStream(head)))

    @Test
    fun `GIF87a and GIF89a bytes labelled image gif are sent as GIFs, not re-encoded`() {
        assertEquals(PrepareRoute.Gif, route("image/gif", GIF89A), "GIF89a labelled image/gif")
        assertEquals(PrepareRoute.Gif, route("image/gif", GIF87A), "GIF87a labelled image/gif")
    }

    @Test
    fun `GIF bytes under a wrong or generic label are still sent as GIFs`() {
        assertEquals(PrepareRoute.Gif, route("application/octet-stream", GIF89A), "GIF89a labelled octet-stream")
        assertEquals(PrepareRoute.Gif, route("image/jpeg", GIF89A), "GIF89a labelled image/jpeg")
    }

    @Test
    fun `a JPEG labelled image gif is re-encoded, so a mislabel cannot skip the metadata strip`() {
        assertEquals(PrepareRoute.Sanitize, route("image/gif", JPEG), "JPEG labelled image/gif")
    }

    @Test
    fun `photos are still re-encoded and other files are sent as they are`() {
        assertEquals(PrepareRoute.Sanitize, route("image/jpeg", JPEG), "JPEG")
        assertEquals(PrepareRoute.Sanitize, route("application/octet-stream", JPEG), "mislabelled JPEG")
        assertEquals(PrepareRoute.Sanitize, route("image/heic", OTHER), "an image/* the bytes do not name")
        assertEquals(PrepareRoute.AsIs, route("application/pdf", "%PDF-1.7".toByteArray()), "PDF")
        assertEquals(PrepareRoute.AsIs, route("video/mp4", OTHER), "video")
    }

    private companion object {
        val GIF89A = "GIF89a\u0001\u0000\u0001\u0000\u0080\u0000".toByteArray(Charsets.ISO_8859_1)
        val GIF87A = "GIF87a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, 0)
        val OTHER = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte())
    }
}
