package app.msgr.android.attachments

import android.content.res.Resources
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.drawable.toDrawable
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer

/**
 * Decodes a received GIF for its bubble (MSGR-5.14-ANDROID), from the decrypted bytes in memory only — never a
 * plaintext file. API 28+: ImageDecoder's [AnimatedImageDrawable], looping forever. API 26-27 (minSdk 26 has no
 * animated decoder): the first frame as a still BitmapDrawable. Either is downsampled so its longest edge is at most
 * the given bound. A malformed GIF throws (ImageDecoder.DecodeException is an IOException) or returns null; the caller
 * ([app.msgr.android.ui.conversation.GifDecoding]) turns both into the generic file presentation.
 */
object GifPlayback {
    /** [bytes] as a drawable at most [maxEdge] pixels on its longest edge, or null when they do not decode. */
    fun decode(
        resources: Resources,
        bytes: ByteArray,
        maxEdge: Int,
    ): Drawable? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        animated(bytes, maxEdge)
    } else {
        AttachmentBitmaps.decode(maxEdge) { ByteArrayInputStream(bytes) }?.toDrawable(resources)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun animated(
        bytes: ByteArray,
        maxEdge: Int,
    ): Drawable {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        val drawable =
            ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                // The declared size is the sender's: bound the decode like every photo (AttachmentBitmaps).
                val sample = AttachmentBitmaps.sampleSize(info.size.width, info.size.height, maxEdge)
                if (sample > 1) decoder.setTargetSampleSize(sample)
            }
        (drawable as? AnimatedImageDrawable)?.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        return drawable
    }
}
