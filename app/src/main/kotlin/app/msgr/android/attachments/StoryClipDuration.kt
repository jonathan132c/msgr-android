package app.msgr.android.attachments

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

/**
 * How long a picked library video runs (MSGR-23.8-ANDROID), read straight from its content Uri with
 * [MediaMetadataRetriever.setDataSource] — the provider's own descriptor, never a plaintext copy of the clip — so the
 * New story screen can refuse a video over 30 seconds before anything is staged, encrypted or uploaded.
 */
object StoryClipDuration {
    /** The clip's duration in milliseconds, or null when it cannot be read (a story then refuses it too). */
    @Suppress("TooGenericExceptionCaught") // A provider or codec failure of any kind is the same answer: unknown.
    fun durationMs(
        context: Context,
        uri: Uri,
    ): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }
}
