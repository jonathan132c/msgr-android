package app.msgr.android.profile

import android.graphics.Bitmap
import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.core.profile.ProfileCipher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * A picked photo made into a profile avatar (MSGR-2.8-ANDROID): decoded bounded to [MAX_EDGE] px, re-encoded as JPEG
 * (pixels only, so every metadata tag — GPS included — is gone, and [ImageSanitizer.requireNoLocation] proves it), and
 * refused when it would still encrypt to more than the server's 1 MiB. In memory only; nothing touches disk.
 */
object AvatarImage {
    /** The longest edge an avatar keeps: plenty for a 48dp tile, and far below 1 MiB as JPEG. */
    const val MAX_EDGE = 512

    private const val QUALITY = 85

    /** The avatar JPEG of the image [open] reads (opened twice); throws IOException when it cannot be one. */
    fun prepare(open: () -> InputStream): ByteArray {
        val bitmap = AttachmentBitmaps.decode(MAX_EDGE, open)
        val out = ByteArrayOutputStream()
        val written = bitmap?.compress(Bitmap.CompressFormat.JPEG, QUALITY, out) == true
        bitmap?.recycle()
        val jpeg = out.toByteArray()
        if (!written || jpeg.size > ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES) throw IOException("not a usable avatar")
        ImageSanitizer.requireNoLocation(jpeg)
        return jpeg
    }

    /**
     * [jpeg] decoded for display, or null when it is not an image. Bounded to [MAX_EDGE] px like [prepare]: a
     * contact's avatar is exactly the bytes the peer uploaded (only its ciphertext size is capped), so its declared
     * dimensions are untrusted and a full-resolution decode could exhaust memory (MSGR-2.14-ANDROID review).
     */
    fun decode(jpeg: ByteArray): Bitmap? = AttachmentBitmaps.decode(MAX_EDGE) { ByteArrayInputStream(jpeg) }
}
