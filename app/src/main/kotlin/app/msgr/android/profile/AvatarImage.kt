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
 * A picked photo made into a profile avatar (MSGR-2.8-ANDROID): decoded bounded to [MAX_EDGE] px, turned upright by its
 * EXIF orientation (MSGR-2.16-ANDROID), re-encoded as JPEG
 * (pixels only, so every metadata tag — GPS included — is gone, and [ImageSanitizer.requireNoLocation] proves it), and
 * refused when it would still encrypt to more than the server's 1 MiB. In memory only; nothing touches disk.
 */
object AvatarImage {
    /** The longest edge an avatar keeps: plenty for a 48dp tile, and far below 1 MiB as JPEG. */
    const val MAX_EDGE = 512

    /**
     * The longest edge a contact's avatar is decoded to for display (MSGR-11.52-ANDROID review): the tiles draw at
     * 40-48dp, at most 192 px even at xxxhdpi, so half of [MAX_EDGE] loses nothing on screen — and at 256 KiB of
     * ARGB_8888 pixels a tile, ContactAvatars' full 64-account capacity fits its 16 MiB budget.
     */
    const val DISPLAY_EDGE = MAX_EDGE / 2

    private const val QUALITY = 85

    /**
     * The avatar JPEG of the image [open] reads (opened three times: its EXIF orientation, its bounds, its pixels);
     * throws IOException when it cannot be one. A camera stores unrotated pixels plus an orientation tag, which the
     * pixels-only re-encode would drop, so the bitmap is turned upright first (MSGR-2.16-ANDROID) by the same step a
     * sent photo uses, [ImageSanitizer.turnUpright].
     */
    fun prepare(open: () -> InputStream): ByteArray {
        val rotation = ImageSanitizer.rotationDegrees(open)
        val decoded = AttachmentBitmaps.decode(MAX_EDGE, open) ?: throw IOException("not a usable avatar")
        val upright = ImageSanitizer.turnUpright(decoded, rotation)
        val out = ByteArrayOutputStream()
        val written =
            try {
                upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            } finally {
                upright.recycle()
            }
        val jpeg = out.toByteArray()
        if (!written || jpeg.size > ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES) throw IOException("not a usable avatar")
        ImageSanitizer.requireNoLocation(jpeg)
        return jpeg
    }

    /**
     * [jpeg] decoded for display, or null when it is not an image. Bounded to [DISPLAY_EDGE] px: a contact's avatar
     * is exactly the bytes the peer uploaded (only its ciphertext size is capped), so its declared dimensions are
     * untrusted and a full-resolution decode could exhaust memory (MSGR-2.14-ANDROID review); and the display size,
     * not the upload size, keeps a chat list's worth of decoded tiles inside the cache's byte budget (MSGR-11.52).
     */
    fun decode(jpeg: ByteArray): Bitmap? = AttachmentBitmaps.decode(DISPLAY_EDGE) { ByteArrayInputStream(jpeg) }
}
