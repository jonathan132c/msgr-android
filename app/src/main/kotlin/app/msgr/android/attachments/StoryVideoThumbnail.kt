package app.msgr.android.attachments

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import app.msgr.core.stories.StoredStory

/** Reads a frame without extracting the encrypted story onto disk. */
internal fun storyVideoThumbnail(store: EncryptedStoryStore, story: StoredStory): Bitmap? {
    val size = story.attachment?.size ?: return null
    val cursor = StoryPlaintextCursor(store, story)
    val source = object : MediaDataSource() {
        override fun getSize(): Long = size

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= size) return -1
            val input = cursor.take(position)
            var read = 0
            try {
                read = input.read(buffer, offset, minOf(length.toLong(), size - position).toInt())
                return read
            } finally {
                cursor.park(input, position + read.coerceAtLeast(0))
            }
        }

        override fun close() = cursor.close()
    }
    return source.use {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(source)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB_EDGE, THUMB_EDGE)
            } else {
                retriever.getFrameAtTime(0)
            }
        } finally {
            retriever.release()
        }
    }
}

private const val THUMB_EDGE = 240
