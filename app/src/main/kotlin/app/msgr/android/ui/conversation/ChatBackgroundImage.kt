package app.msgr.android.ui.conversation

import android.graphics.Bitmap
import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.core.conversation.ChatBackgroundStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * A picked photo made into a chat background (MSGR-29.1-ANDROID), like AvatarImage: turned upright and stripped of
 * every metadata tag by [ImageSanitizer] (GPS included, proven by [ImageSanitizer.requireNoLocation]), decoded again
 * bounded to [MAX_EDGE] px and re-encoded as JPEG, then refused when it is still over
 * [ChatBackgroundStore.MAX_IMAGE_BYTES]. In memory only; nothing touches disk until the store writes it into SQLCipher.
 */
internal object ChatBackgroundImage {
    /** The longest edge a background keeps: a phone screen's long side, far below the store's 1 MiB as JPEG. */
    const val MAX_EDGE = 1600

    /** The longest edge a stored background is decoded to for display: the same bound, so nothing is lost on screen. */
    const val DISPLAY_EDGE = MAX_EDGE

    private const val QUALITY = 85

    /** The background JPEG of the image [open] reads (opened several times); IOException when it cannot be one. */
    fun prepare(open: () -> InputStream): ByteArray {
        val upright = ImageSanitizer.sanitize(open)
        val bitmap = AttachmentBitmaps.decode(MAX_EDGE, upright::open) ?: throw IOException("not a usable background")
        val out = ByteArrayOutputStream()
        val written =
            try {
                bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            } finally {
                bitmap.recycle()
            }
        val jpeg = out.toByteArray()
        if (!written || jpeg.size > ChatBackgroundStore.MAX_IMAGE_BYTES) throw IOException("not a usable background")
        ImageSanitizer.requireNoLocation(jpeg)
        return jpeg
    }

    /** Stored [jpeg] decoded for display, or null when it is not an image. */
    fun decode(jpeg: ByteArray): Bitmap? = AttachmentBitmaps.decode(DISPLAY_EDGE) { ByteArrayInputStream(jpeg) }
}
