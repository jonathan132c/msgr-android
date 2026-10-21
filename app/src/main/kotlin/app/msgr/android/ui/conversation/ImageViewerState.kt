package app.msgr.android.ui.conversation

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException

/**
 * The image viewer's state (MSGR-5.8-ANDROID), part of [AttachmentController]: which normal photo is open ([open]) and
 * what the viewer shows for it — loading, a failed download it can retry, a photo that cannot be shown, or the photo,
 * decrypted into memory and decoded on IO like the thumbnails (and sharing their [decoded] cache).
 *
 * Only an ordinary image attachment opens here: never a view-once message or pointer, never a Viewed one. Closing only
 * forgets the open photo; it never runs the view-once teardown. The route keeps it in step with msgr.db ([sync]): when
 * the message is gone (deleted, expired) the viewer closes and its decoded bitmap is dropped; a failed download offers
 * [retry], which sends the attachment back through the runtime's own download pipeline. Main thread only.
 *
 * [store] and [decode] default to the runtime's encrypted store and [AttachmentBitmaps.decode]; they are parameters
 * only so a test can hold a decode mid-flight on IO and dismiss the viewer meanwhile (MSGR-11.43-ANDROID).
 */
// detekt InjectDispatcher: decrypting and decoding a photo is file and CPU work that belongs on IO.
@Suppress("InjectDispatcher")
internal class ImageViewerState(
    private val scope: CoroutineScope,
    private val runtime: () -> MessagingRuntime?,
    private val decoded: LruCache<String, ImageBitmap>,
    private val store: () -> EncryptedAttachmentStore? = { runtime()?.attachments?.store },
    private val decode: (Int, () -> InputStream) -> Bitmap? = AttachmentBitmaps::decode,
) {
    /** The open photo and what the viewer shows for it; null while the viewer is closed. */
    var open by mutableStateOf<ImageOpen?>(null)
        private set

    private var decoding: Job? = null

    /** Opens the viewer on [message]'s attachment [index] — refused unless it is an ordinary image. */
    fun open(
        message: MessageRow,
        index: Int,
    ) {
        if (!viewable(message, index)) return
        decoding?.cancel()
        decoding = null
        open = ImageOpen(message.id, index)
        sync(message)
    }

    /**
     * [message] as msgr.db holds it now, for the open photo; null when it no longer exists. A deleted or expired
     * message, or one that stopped being viewable, closes the viewer and drops its decoded photo; otherwise the viewer
     * follows the attachment's state.
     */
    fun sync(message: MessageRow?) {
        val current = open ?: return
        if (message == null || message.id != current.messageId || !viewable(message, current.index)) {
            dismiss()
            return
        }
        when (message.attachments.first { it.index == current.index }.state) {
            AttachmentState.Pending -> show(current, ImageLoad.Loading)
            AttachmentState.Failed -> show(current, ImageLoad.DownloadFailed)
            // Viewed is refused by viewable() above.
            AttachmentState.Ready, AttachmentState.Viewed -> decodeIfNeeded(current)
        }
    }

    /** "Try again" on a failed download: back through the attachment runtime's download pipeline. */
    fun retry() {
        val current = open?.takeIf { it.load == ImageLoad.DownloadFailed } ?: return
        val ready = runtime() ?: return
        open = current.copy(load = ImageLoad.Loading)
        ready.attachments.retryDownload(current.messageId, current.index)
    }

    /** Back or the X: the viewer closes; the photo stays as it was (an ordinary photo is not consumed by viewing). */
    fun close() {
        decoding?.cancel()
        decoding = null
        open = null
    }

    /** The message is gone: close, and drop the decoded photo so its plaintext does not outlive it in memory. */
    private fun dismiss() {
        val current = open ?: return
        close()
        decoded.remove(key(current.messageId, current.index))
    }

    private fun show(
        current: ImageOpen,
        load: ImageLoad,
    ) {
        decoding?.cancel()
        decoding = null
        if (current.load != load) open = current.copy(load = load)
    }

    /**
     * Decodes the photo unless it already shows, failed to decode, or is decoding. A failed download whose row came
     * back Ready (a retry that worked) decodes again.
     */
    private fun decodeIfNeeded(current: ImageOpen) {
        val settled = current.load is ImageLoad.Ready || current.load == ImageLoad.Unavailable
        if (settled || decoding?.isActive == true) return
        decoding =
            scope.launch {
                // Null: the runtime is not up yet; the route syncs again when it is.
                val load = load(current.messageId, current.index) ?: return@launch
                val now = open
                if (now != null && now.messageId == current.messageId && now.index == current.index) {
                    open = now.copy(load = load)
                }
            }
    }

    /**
     * The stored photo for the viewer: Ready, DownloadFailed when no file is stored for it (a retry downloads it
     * again), Unavailable when the file cannot be decrypted or is no image; null before the runtime is up.
     */
    private suspend fun load(
        messageId: String,
        index: Int,
    ): ImageLoad? {
        val key = key(messageId, index)
        val cached = decoded.get(key)
        val store = store()
        if (cached != null || store == null) return cached?.let { ImageLoad.Ready(it) }
        val loaded =
            withContext(Dispatchers.IO) {
                try {
                    if (!store.exists(messageId, index)) return@withContext ImageLoad.DownloadFailed
                    val bitmap = decode(DISPLAY_EDGE) { store.openPlaintext(messageId, index) }?.asImageBitmap()
                    bitmap?.let { ImageLoad.Ready(it) } ?: ImageLoad.Unavailable
                } catch (e: IOException) {
                    MsgrLogger.error(LOG_TAG, "image_viewer_open_failed", e)
                    ImageLoad.Unavailable
                } catch (e: GeneralSecurityException) {
                    MsgrLogger.error(LOG_TAG, "image_viewer_open_failed", e)
                    ImageLoad.Unavailable
                }
            }
        // MSGR-11.43-ANDROID: cached here, back on the main thread, never inside the IO block. dismiss() cancels this
        // decode and removes the photo on the main thread too, so the two are ordered: a put that ran first is removed
        // by it, and once dismiss() has run, withContext throws CancellationException on resuming instead of returning,
        // so a decode that finishes after the message is gone never puts its plaintext back.
        if (loaded is ImageLoad.Ready) decoded.put(key, loaded.bitmap)
        return loaded
    }

    internal companion object {
        /** The same long-edge bound as the thumbnails, so both share one decoded bitmap. */
        const val DISPLAY_EDGE = 1600

        /** The decoded-photo cache key of attachment [index] of [messageId], shared with the thumbnails. */
        fun key(
            messageId: String,
            index: Int,
        ): String = "$messageId/$index"

        /**
         * Only an ordinary photo: an attachment message (never [MessageKind.ViewOnce]) whose attachment [index] is an
         * image, not view-once, and not Viewed.
         */
        fun viewable(
            message: MessageRow,
            index: Int,
        ): Boolean {
            val attachment = message.attachments.firstOrNull { it.index == index } ?: return false
            return message.kind == MessageKind.Attachment &&
                attachment.pointer.isImage &&
                !attachment.pointer.viewOnce &&
                attachment.state != AttachmentState.Viewed
        }
    }
}

/**
 * Keeps [viewer]'s open photo in step with msgr.db (MSGR-5.8-ANDROID): the open message is looked up in msgr.db after
 * every write to the messages tables ([MessageDao.changes]) and once the [runtime] is up. Never by the conversation's
 * loaded window: a photo older than the window is not gone, and a photo outside it that is deleted or expires leaves
 * the window's rows unchanged, so a window re-read would never notice. A failed lookup changes nothing.
 */
@Composable
internal fun SyncOpenImage(
    viewer: ImageViewerState,
    messageDao: MessageDao?,
    runtime: MessagingRuntime?,
) {
    val openId = viewer.open?.messageId
    LaunchedEffect(openId, messageDao, runtime) {
        val id = openId ?: return@LaunchedEffect
        val dao = messageDao ?: return@LaunchedEffect
        // A StateFlow: conflated, so a burst of writes costs one lookup per collection, not one per write.
        dao.changes.collect {
            val row =
                try {
                    withContext(MsgrDb.dispatcher) { dao.message(id) }
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    // detekt TooGenericExceptionCaught: a failed read (SQLCipher, I/O) must not close the viewer.
                    @Suppress("TooGenericExceptionCaught") e: Exception,
                ) {
                    MsgrLogger.error(LOG_TAG, "image_viewer_lookup_failed", e)
                    return@collect
                }
            viewer.sync(row)
        }
    }
}

private const val LOG_TAG = "msgr.conversation"
