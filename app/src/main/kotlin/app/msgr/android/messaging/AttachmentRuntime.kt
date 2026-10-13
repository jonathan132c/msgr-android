package app.msgr.android.messaging

import android.content.Context
import android.net.Uri
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.FileAttachmentSource
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.ImageSignature
import app.msgr.android.attachments.UriAttachmentSource
import app.msgr.android.log.MsgrLogger
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.Outbox
import app.msgr.core.messaging.StoredAttachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** What a send of attachments came to, for the screen: sent (queued), too large, or failed. */
enum class AttachmentSendOutcome { Queued, TooLarge, Failed }

/** One file picked to send, already prepared: its [source] and what its pointer says beyond the bytes. */
class PreparedAttachment(
    val source: AttachmentSource,
    val options: AttachmentOptions,
) {
    override fun toString(): String = "PreparedAttachment(${source.contentType})"
}

/**
 * The attachment half of the messaging runtime (MSGR-5.4-ANDROID), kept out of Messaging.kt:
 *
 * - send: images are re-encoded first ([ImageSanitizer], no GPS EXIF survives), then each file is encrypted and
 *   uploaded on IO OUTSIDE the protocol lock — a 100 MiB PUT must not hold PreKeySync.mutex — and only then is the
 *   pointer message queued under the lock ([Outbox.enqueueAttachment]) and the OutboxRunner woken. A non-view-once
 *   attachment keeps a local copy in the [store] (an EncryptedFile) so the sender can open it; a view-once original
 *   is never kept at all.
 * - receive: each stored attachment row is downloaded off the lock, store writes hopped onto msgr.db's writer by
 *   [messages] (the dbHopping proxy); [downloadPending] picks up whatever an earlier process left Pending.
 * - view-once: [closeViewOnce] deletes the EncryptedFile and marks the attachment Viewed ("Photo viewed").
 */
// detekt LongParameterList: the runtime IS the wiring of these parts; Messaging.build is the only constructor call.
@Suppress("LongParameterList")
class AttachmentRuntime internal constructor(
    private val app: Context,
    private val messages: MessageStore,
    private val outbox: Outbox,
    private val uploader: AttachmentUploader,
    private val downloader: AttachmentDownloader,
    /** The encrypted attachment store the screen reads from. */
    val store: EncryptedAttachmentStore,
    private val scope: CoroutineScope,
) {
    private val inFlight = HashSet<String>()

    /** Prepares and sends [uris] picked in [conversation]; [viewOnce] applies to a single photo only. */
    // detekt InjectDispatcher: file reads, image decoding and the upload belong on IO.
    @Suppress("InjectDispatcher")
    suspend fun sendPicked(
        conversation: ConversationRow,
        uris: List<Uri>,
        viewOnce: Boolean,
    ): AttachmentSendOutcome {
        val prepared =
            withContext(Dispatchers.IO) {
                try {
                    uris.map { prepare(it, viewOnce && uris.size == 1) }
                } catch (e: IOException) {
                    MsgrLogger.error(TAG, "attachment_prepare_failed", e)
                    null
                }
            } ?: return AttachmentSendOutcome.Failed
        val viewOncePhoto = prepared.singleOrNull()?.options?.viewOnce == true
        val kind = if (viewOncePhoto) MessageKind.ViewOnce else MessageKind.Attachment
        return send(conversation, kind, prepared, body = null)
    }

    /** Sends the voice note recorded in [recording] ([durationMs] long), then deletes the recording. */
    suspend fun sendVoice(
        conversation: ConversationRow,
        recording: File,
        durationMs: Long,
    ): AttachmentSendOutcome = try {
        val source = FileAttachmentSource(recording, AttachmentPointer.VOICE_CONTENT_TYPE)
        val voice = PreparedAttachment(source, AttachmentOptions(durationMs = durationMs))
        send(conversation, MessageKind.Voice, listOf(voice), body = durationMs.toString())
    } finally {
        recording.delete()
    }

    /** Downloads every Pending attachment of [messageId] in the background; a second call while one runs is a no-op. */
    fun download(messageId: String) {
        if (!synchronized(inFlight) { inFlight.add(messageId) }) return
        scope.launch {
            try {
                Messaging.guarded("attachment_download_failed") {
                    val row = messages.message(messageId) ?: return@guarded
                    downloader.download(row)
                }
            } finally {
                synchronized(inFlight) { inFlight.remove(messageId) }
            }
        }
    }

    /** Downloads whatever is still Pending (once per runtime: on start). */
    fun downloadPending() {
        scope.launch {
            Messaging.guarded("attachment_pending_failed") {
                messages.pendingDownloads().forEach { download(it.id) }
            }
        }
    }

    /**
     * The view-once viewer closed: the photo's EncryptedFile is deleted and the row reads "Photo viewed". Runs on the
     * runtime's own scope, so leaving the screen right after closing cannot cancel the deletion.
     */
    fun closeViewOnce(messageId: String) {
        scope.launch {
            Messaging.guarded("view_once_close_failed") {
                store.deleteMessage(messageId)
                messages.setAttachmentState(messageId, 0, AttachmentState.Viewed)
            }
        }
    }

    /**
     * Runs [block] (a send) on the runtime's own scope — an upload must not be cancelled because the user left the
     * conversation — and hands its outcome to [onDone] on the main thread.
     */
    fun launchSend(
        block: suspend AttachmentRuntime.() -> AttachmentSendOutcome,
        onDone: (AttachmentSendOutcome) -> Unit,
    ) {
        scope.launch {
            val outcome = Messaging.guarded("attachment_send_failed") { block() } ?: AttachmentSendOutcome.Failed
            withContext(Dispatchers.Main) { onDone(outcome) }
        }
    }

    // detekt InjectDispatcher: the upload runs on IO outside the protocol lock; only the enqueue takes it.
    // ReturnCount: a failed and a too-large upload each end early with their own outcome.
    @Suppress("InjectDispatcher", "ReturnCount")
    private suspend fun send(
        conversation: ConversationRow,
        kind: MessageKind,
        prepared: List<PreparedAttachment>,
        body: String?,
    ): AttachmentSendOutcome {
        val id = UUID.randomUUID().toString()
        val stored =
            withContext(Dispatchers.IO) { uploadAll(id, prepared) }
                ?: return AttachmentSendOutcome.Failed
        if (stored.isEmpty()) return AttachmentSendOutcome.TooLarge
        Messaging.protocolWork { outbox.enqueueAttachment(conversation.id, kind, stored, body, id) }
        OutboxRunner.start(app)
        return AttachmentSendOutcome.Queued
    }

    /**
     * Uploads every attachment and keeps the local copies; null when one failed, empty when one was too large. A
     * partial batch is rolled back: its outbox files and local copies are deleted.
     */
    private fun uploadAll(
        messageId: String,
        prepared: List<PreparedAttachment>,
    ): List<StoredAttachment>? {
        val done = mutableListOf<StoredAttachment>()
        prepared.forEachIndexed { index, attachment ->
            when (val result = uploader.upload(attachment.source, attachment.options)) {
                is AttachmentUploadResult.Uploaded -> done += keepLocalCopy(messageId, index, attachment, result)
                else -> {
                    done.forEach { it.outboxFile?.let(store::deleteOutboxFile) }
                    store.deleteMessage(messageId)
                    MsgrLogger.warn(TAG, "attachment_send_refused")
                    return if (result == AttachmentUploadResult.TooLarge) emptyList() else null
                }
            }
        }
        return done
    }

    private fun keepLocalCopy(
        messageId: String,
        index: Int,
        attachment: PreparedAttachment,
        uploaded: AttachmentUploadResult.Uploaded,
    ): StoredAttachment {
        if (attachment.options.viewOnce) {
            return StoredAttachment(index, uploaded.pointer, AttachmentState.Viewed, uploaded.outboxFileName)
        }
        attachment.source.open().use { input -> store.open(messageId, index).use { input.copyTo(it) } }
        return StoredAttachment(index, uploaded.pointer, AttachmentState.Ready, uploaded.outboxFileName)
    }

    /**
     * A photo is re-encoded (metadata stripped) whether the provider calls it image/\* or the bytes say JPEG, PNG or
     * WebP, so a mislabelled JPEG keeps no GPS EXIF. Known limit: videos and other files are sent as they are.
     */
    private fun prepare(
        uri: Uri,
        viewOnce: Boolean,
    ): PreparedAttachment {
        val source = UriAttachmentSource(app, uri)
        val image = source.contentType.startsWith(IMAGE) || source.open().use(ImageSignature::matches)
        if (!image) return PreparedAttachment(source, AttachmentOptions())
        val sanitized = ImageSanitizer.sanitize(source::open)
        return PreparedAttachment(sanitized, AttachmentOptions(viewOnce, sanitized.width, sanitized.height))
    }

    private companion object {
        const val TAG = "msgr.attachments"
        const val IMAGE = "image/"
    }
}
