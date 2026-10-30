package app.msgr.android.ui.conversation

import app.msgr.android.attachments.ImageSignature
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.StoredAttachment

/**
 * How [AttachmentBubble] presents one attachment (MSGR-5.4-ANDROID; MSGR-5.14-ANDROID added [AnimatedGif]). Pure, so
 * the dispatch unit-tests on the JVM without composing anything.
 */
internal enum class AttachmentBubbleKind {
    /** The download failed: "Couldn't open attachment". */
    Failed,

    /** Still downloading: "Downloading attachment". */
    Pending,

    /** A GIF (image/gif within [app.msgr.core.content.AttachmentPointer.MAX_GIF_BYTES]): played animated, looping. */
    AnimatedGif,

    /** Any other photo: its still thumbnail. */
    Photo,

    /** Anything else, and a GIF that cannot be decoded: the page glyph and its name. */
    File,
    ;

    /** Picking the presentation. */
    companion object {
        /** The presentation of [attachment] by its state and its pointer's content type. */
        fun of(attachment: StoredAttachment): AttachmentBubbleKind = when {
            attachment.state == AttachmentState.Failed -> Failed
            attachment.state == AttachmentState.Pending -> Pending
            attachment.pointer.isGif -> AnimatedGif
            attachment.pointer.isImage -> Photo
            else -> File
        }

        /**
         * What an [AnimatedGif] attachment shows once its bytes were read and decoded: the animation, or — when they
         * were missing or did not decode — the generic [File] presentation; null while it still loads.
         */
        fun shownAs(load: GifLoad<*>): AttachmentBubbleKind? = when (load) {
            GifLoad.Loading -> null
            is GifLoad.Playing -> AnimatedGif
            GifLoad.Fallback -> File
        }
    }
}

/** A GIF's load for its bubble: still loading, decoded and playing [Playing.image], or not decodable ([Fallback]). */
sealed interface GifLoad<out T : Any> {
    /** Reading and decoding on IO. */
    data object Loading : GifLoad<Nothing>

    /** Missing, unreadable, not a GIF, or not decodable: the bubble shows the generic file presentation. */
    data object Fallback : GifLoad<Nothing>

    /** The decoded animation, in memory only. */
    class Playing<T : Any>(
        val image: T,
    ) : GifLoad<T>
}

/** The decode step of a GIF bubble, apart from the platform decoder so malformed bytes are testable on the JVM. */
internal object GifDecoding {
    /**
     * [bytes] (the decrypted attachment, null when it could not be read) decoded by [decode]: bytes that do not start
     * with a GIF signature never reach the decoder, and a decoder that returns null or throws — malformed or truncated
     * bytes, a heap near its limit — gives [GifLoad.Fallback], never an exception into the conversation screen.
     */
    // detekt TooGenericExceptionCaught: whatever a decoder throws on peer-supplied bytes (IOException,
    // IllegalArgumentException, IllegalStateException), the bubble falls back the same way.
    @Suppress("TooGenericExceptionCaught")
    fun <T : Any> load(
        bytes: ByteArray?,
        decode: (ByteArray) -> T?,
    ): GifLoad<T> {
        if (bytes == null || !ImageSignature.isGif(bytes)) return GifLoad.Fallback
        val image =
            try {
                decode(bytes)
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                // Bounded by MAX_GIF_BYTES, so this is a heap already near its limit: fall back, never crash.
                null
            }
        return image?.let { GifLoad.Playing(it) } ?: GifLoad.Fallback
    }
}
