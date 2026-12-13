package app.msgr.android.messaging

import android.content.Context
import android.net.Uri
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.CaptureMediaStripper
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.FileAttachmentSource
import app.msgr.android.attachments.GifSource
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.ImageSignature
import app.msgr.android.attachments.PrepareRoute
import app.msgr.android.attachments.StrippedCapture
import app.msgr.android.attachments.UriAttachmentSource
import app.msgr.android.attachments.VideoTextBurner
import app.msgr.android.log.MsgrLogger
import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.groups.AttachmentDelivered
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.log.Logger
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.CaptureSend
import app.msgr.core.messaging.CaptureUpload
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.StoryPost
import app.msgr.core.messaging.ViewOnce
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** What a send of attachments came to, for the screen: sent (queued), too large, or failed. */
enum class AttachmentSendOutcome { Queued, TooLarge, Failed }

/**
 * MSGR-6.14-ANDROID: the screen's outcome of a delivered send — a queued 1:1 message or a group batch the relay took is
 * Queued (the outgoing tone plays); a group send that failed or was refused is Failed, never reported as sent.
 */
internal fun AttachmentDelivered.toSendOutcome(): AttachmentSendOutcome = when (this) {
    AttachmentDelivered.Queued, AttachmentDelivered.Sent -> AttachmentSendOutcome.Queued
    AttachmentDelivered.Failed, AttachmentDelivered.Refused -> AttachmentSendOutcome.Failed
}

/** How [AttachmentRuntime.sendCapture] came out for the review screen: sent on, too large, or failed (capture kept). */
enum class CaptureSendOutcome { Enqueued, TooLarge, Failed }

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
 * - send: images are re-encoded first ([ImageSanitizer], no GPS EXIF survives; a GIF is not re-encoded so it stays
 *   animated, MSGR-5.14-ANDROID, only its metadata blocks dropped, MSGR-11.68-ANDROID), then each file is encrypted and
 *   uploaded on IO OUTSIDE the protocol lock — a 100 MiB PUT must not hold PreKeySync.mutex — and only then is the
 *   pointer message queued under the lock (Outbox.enqueueAttachment) and the OutboxRunner woken — or, in a group
 *   (MSGR-6.14-ANDROID), sent once through the group send path ([AttachmentDelivery]). A non-view-once
 *   attachment keeps a local copy in the [store] (an EncryptedFile) so the sender can open it; a view-once original
 *   is never kept at all.
 * - receive: each stored attachment row is downloaded off the lock, store writes hopped onto msgr.db's writer by
 *   [messages] (the dbHopping proxy); [downloadPending] picks up whatever an earlier process left Pending. At most
 *   [MAX_PARALLEL_DOWNLOADS] run at once; the rest wait their turn (MSGR-11.22-ANDROID).
 * - view-once: [closeViewOnce] deletes the EncryptedFile and marks the attachment Viewed ("Photo viewed").
 * - retry (MSGR-5.8-ANDROID): [retryDownload] sends a failed or missing ordinary attachment through [download] again.
 */
// detekt LongParameterList: the runtime IS the wiring of these parts; Messaging.build is the only constructor call.
// TooManyFunctions: one door per attachment flow (pick, voice, download, view-once close, preview thumbnail
// upload and local copy), all sharing the one uploader, store and scope.
@Suppress("LongParameterList", "TooManyFunctions")
class AttachmentRuntime internal constructor(
    private val app: Context,
    private val messages: MessageStore,
    /** Outbox for a 1:1 chat, the group send path for a group (MSGR-6.14-ANDROID). */
    private val delivery: AttachmentDelivery,
    private val uploader: AttachmentUploader,
    private val downloader: AttachmentDownloader,
    /** The encrypted attachment store the screen reads from. */
    val store: EncryptedAttachmentStore,
    private val scope: CoroutineScope,
) {
    private val inFlight = HashSet<String>()

    /** Messages asked to download again while their download ran (guarded by [inFlight]'s lock). */
    private val again = HashSet<String>()

    /**
     * Bounds the blocking downloads (MSGR-11.22-ANDROID): [downloadPending] after a long offline spell would otherwise
     * launch one per message at once, each holding an IO thread, a socket and a staged ciphertext file.
     */
    private val downloads = Semaphore(MAX_PARALLEL_DOWNLOADS)

    /** Prepares and sends [uris] picked in [conversation]; [viewOnce] applies to a single photo only. */
    // detekt InjectDispatcher: file reads, image decoding and the upload belong on IO.
    @Suppress("InjectDispatcher")
    suspend fun sendPicked(
        conversation: ConversationRow,
        uris: List<Uri>,
        viewOnce: Boolean,
        pickedVideo: Boolean = false,
    ): AttachmentSendOutcome {
        val prepared =
            withContext(Dispatchers.IO) {
                try {
                    uris.map { prepare(it, viewOnce && uris.size == 1, pickedVideo) }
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

    /**
     * Downloads every Pending attachment of [messageId] in the background. A second call while one runs or waits does
     * not start another, but makes the running one pass once more when it ends: a "Try again" that set the row back to
     * Pending while the previous attempt was still finishing (e.g. its backup-media fallback) is never swallowed and
     * left Pending. Waits for one of the [MAX_PARALLEL_DOWNLOADS] slots first.
     */
    fun download(messageId: String) {
        val started =
            synchronized(inFlight) {
                inFlight.add(messageId).also { if (!it) again.add(messageId) }
            }
        if (!started) return
        scope.launch {
            var ended = false
            try {
                do {
                    downloadOnce(messageId)
                } while (passAgain(messageId))
                ended = true
            } finally {
                // Cancelled or thrown mid-pass: release the message so a later call can start it again.
                if (!ended) {
                    synchronized(inFlight) {
                        inFlight.remove(messageId)
                        again.remove(messageId)
                    }
                }
            }
        }
    }

    private suspend fun downloadOnce(messageId: String) {
        downloads.withPermit {
            Messaging.guarded("attachment_download_failed") {
                val row = messages.message(messageId) ?: return@guarded
                val expiredVideo = row.attachments.any { it.pointer.expireAfterSendSeconds != null } &&
                    row.expireAt?.let { it <= System.currentTimeMillis() } == true
                if (expiredVideo) return@guarded
                val failed = downloader.download(row).filterValues { it == AttachmentState.Failed }.keys
                // MSGR-9.2-ANDROID: a restored attachment the relay no longer holds (past its 45 days) opens
                // from the paid backup tier's media copy instead — lazily, on this first open — when a
                // restore left its recovery key on the device. Anything else that failed stays Failed.
                row.attachments.filter { it.index in failed }.forEach { attachment ->
                    val id = attachment.pointer.attachmentId
                    if (BackupRuntime.restoreMedia(app, row.id, attachment.index, id, store)) {
                        messages.setAttachmentState(row.id, attachment.index, AttachmentState.Ready)
                    }
                }
            }
        }
    }

    /**
     * Whether [messageId]'s download must pass once more; when not, it leaves [inFlight] under the same lock, so a
     * call racing the end either lands in [again] before this check or starts a fresh download after it.
     */
    private fun passAgain(messageId: String): Boolean = synchronized(inFlight) {
        again.remove(messageId).also { if (!it) inFlight.remove(messageId) }
    }

    /**
     * The image viewer's "Try again" (MSGR-5.8-ANDROID): attachment [index] of [messageId] goes back to Pending and
     * through [download] again, off the protocol lock, like any other download. Only an ordinary photo or file: a
     * view-once attachment, or one already Viewed, is never fetched again, so a consumed photo cannot come back.
     */
    fun retryDownload(
        messageId: String,
        index: Int,
    ) {
        scope.launch {
            val queued =
                Messaging.guarded("attachment_retry_failed") {
                    val row = messages.message(messageId)
                    val attachment = row?.attachments?.firstOrNull { it.index == index }
                    val retryable =
                        row?.kind == MessageKind.Attachment &&
                            attachment != null &&
                            !attachment.pointer.viewOnce &&
                            attachment.state != AttachmentState.Viewed
                    retryable && messages.setAttachmentState(messageId, index, AttachmentState.Pending)
                }
            if (queued == true) download(messageId)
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
                ViewOnce.consume(messages, store::deleteMessage, messageId)
            }
        }
    }

    /**
     * Encrypts and uploads a link-preview thumbnail (MSGR-5.12-ANDROID) exactly like any attachment, so the receiver
     * downloads it from the relay (digest checked before decrypt) and never from the linked site. Blocking: the
     * preview generator calls it on IO, off the protocol lock.
     */
    internal fun uploadPreviewImage(
        source: AttachmentSource,
        options: AttachmentOptions,
    ): AttachmentUploadResult = uploader.upload(source, options)

    /**
     * Keeps the sender's local copy of a sent preview's thumbnail as attachment [index] of [messageId] (the
     * encrypted store, like a sent photo), so the sender's own card shows it. Blocking file I/O.
     */
    internal fun keepPreviewCopy(
        messageId: String,
        index: Int,
        jpeg: ByteArray,
    ) {
        store.open(messageId, index).use { it.write(jpeg) }
    }

    /**
     * MSGR-31.19-ANDROID: sends camera capture [captureId] to everything in [plan] with [caption], on the runtime's own
     * scope (leaving the review cannot cancel an upload). In order, all off the main thread ([CaptureSendPipeline]):
     * [edits] (MSGR-31.22-ANDROID, REQUIRED so no caller silently drops them) are flattened into the photo once, then
     * its metadata is stripped IN PLACE ([CaptureMediaStripper]) so every path below reads the flattened, stripped
     * bytes; then [CaptureSend] encrypts and uploads ONCE and gives each chat its own end-to-end encrypted message;
     * then My story is posted through [story] — MSGR-23.8's path, with its own audience. [onDone] gets Enqueued on
     * the main thread as soon as every chat row exists (the review closes then), or a failure, in which case the
     * capture is KEPT for another try and [CaptureSendResult.editsCommitted] says whether the edits are already in
     * it. The capture is deleted once the chats and the story are done with it. Logs are event names only.
     */
    // detekt InjectDispatcher: the strip, the upload and the capture's delete are blocking file and codec work on IO.
    // detekt LongParameterList: the capture, its plan, caption and edits, the story and logger seams and the answer.
    @Suppress("InjectDispatcher", "LongParameterList")
    fun sendCapture(
        captureId: String,
        plan: CaptureSendPlan,
        caption: String?,
        edits: PhotoEdits,
        story: StoryPublishing?,
        logger: Logger = MsgrLogger,
        onDone: (CaptureSendResult) -> Unit,
    ) {
        scope.launch {
            // The first answer wins: the early one (every chat row exists) or the final one from the send's return.
            val answered = AtomicBoolean(false)
            val committed = AtomicBoolean(false)
            val answer: (CaptureSendResult) -> Unit = { result ->
                if (answered.compareAndSet(false, true)) scope.launch(Dispatchers.Main) { onDone(result) }
            }
            val result =
                Messaging.guarded("capture_send_failed") {
                    withContext(Dispatchers.IO) {
                        runCapture(captureId, plan, caption, edits, story, logger, committed) {
                            // The chat rows exist: the outbox sends them and the review closes, while the story posts.
                            OutboxRunner.start(app)
                            ExpiryRunner.wake()
                            answer(CaptureSendResult(CaptureSendOutcome.Enqueued, committed.get()))
                        }
                    }
                } ?: CaptureSendResult(CaptureSendOutcome.Failed, committed.get())
            answer(result)
            if (result.outcome == CaptureSendOutcome.Enqueued) {
                withContext(Dispatchers.IO) { CaptureStore(app).delete(captureId) }
            }
        }
    }

    // detekt LongParameterList: the capture, its recipients, caption and edits, the story and logger seams, the flag
    // the pipeline sets once the edits are in the stored capture, and the early answer.
    @Suppress("LongParameterList")
    private suspend fun runCapture(
        captureId: String,
        plan: CaptureSendPlan,
        caption: String?,
        edits: PhotoEdits,
        story: StoryPublishing?,
        logger: Logger,
        committed: AtomicBoolean,
        enqueued: () -> Unit,
    ): CaptureSendResult {
        val captures = CaptureStore(app)
        val stripper = CaptureMediaStripper(captures)
        // MSGR-31.7-ANDROID: the plan's hd is the one signal that picks the original size over the standard.
        val quality = CaptureQuality.of(plan.hd)
        val face = { EditTextFace.display(app) }
        val pipeline =
            CaptureSendPipeline(
                isVideo = captures::isVideo,
                read = captures::read,
                flatten = { bytes, list -> CaptureEditFlattener.flatten(bytes, list, quality, face()) },
                stripPhoto = { id, bytes -> stripper.stripPhoto(id, bytes, quality) },
                burnVideo = { id, list -> VideoTextBurner.burn(app, captures, id, list, face()) },
                stripVideo = { id -> stripper.strip(id, quality) },
                send = { stripped -> uploadCapture(captureId, plan, caption, story, logger, stripped, enqueued) },
                logger = logger,
                committed = committed,
            )
        return pipeline.run(captureId, edits)
    }

    // detekt LongParameterList: the capture, its recipients and caption, the story and logger seams, the stripped
    // capture's options and the early answer.
    @Suppress("LongParameterList")
    private suspend fun uploadCapture(
        captureId: String,
        plan: CaptureSendPlan,
        caption: String?,
        story: StoryPublishing?,
        logger: Logger,
        stripped: StrippedCapture,
        enqueued: () -> Unit,
    ): CaptureSendOutcome {
        val send =
            CaptureSend(
                uploader = uploader,
                delivery = delivery,
                directConversation = { aci, now -> messages.directConversation(aci, now) },
                keepCopy = { id, index, source ->
                    source.open().use { input -> store.open(id, index).use { input.copyTo(it) } }
                },
                deleteOutboxFile = store::deleteOutboxFile,
                discardLocal = store::deleteMessage,
                story = StoryPost { story?.post(StoryMediaInput.Capture(captureId)) ?: false },
                protocolWork = { Messaging.protocolWork(it) },
                clock = System::currentTimeMillis,
                logger = logger,
            )
        val media = StoryMediaInput.Capture(captureId).source(app)
        val report = send.send(media, stripped.options, caption, plan, enqueued)
        return when {
            report.upload == CaptureUpload.TooLarge -> CaptureSendOutcome.TooLarge
            report.upload == CaptureUpload.Failed -> CaptureSendOutcome.Failed
            report.upload == CaptureUpload.NotNeeded && !report.story -> CaptureSendOutcome.Failed
            else -> CaptureSendOutcome.Enqueued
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
        val delivered = Messaging.protocolWork { delivery.deliver(conversation, kind, stored, body, id) }
        if (delivered == AttachmentDelivered.Queued) OutboxRunner.start(app)
        // MSGR-5.2-ANDROID: a timed attachment's countdown started at enqueue (or at the group send).
        if (delivered != AttachmentDelivered.Refused) ExpiryRunner.wake()
        return delivered.toSendOutcome()
    }

    /**
     * Uploads every attachment and keeps the local copies; null when one failed, empty when one was too large. A
     * partial batch is rolled back: its outbox files and local copies are deleted. A local copy that fails after its
     * upload (MSGR-11.22-ANDROID) gets the same rollback, including that upload's own outbox file, and then rethrows
     * so the send still reports failed.
     */
    private fun uploadAll(
        messageId: String,
        prepared: List<PreparedAttachment>,
    ): List<StoredAttachment>? {
        val done = mutableListOf<StoredAttachment>()
        // Deletes a batch that will not be sent: the given outbox files and every local copy kept for messageId.
        val rollBack = { outboxFiles: List<String> ->
            outboxFiles.forEach(store::deleteOutboxFile)
            store.deleteMessage(messageId)
        }
        prepared.forEachIndexed { index, attachment ->
            when (val result = uploader.upload(attachment.source, attachment.options)) {
                is AttachmentUploadResult.Uploaded ->
                    done +=
                        try {
                            keepLocalCopy(messageId, index, attachment, result)
                        } catch (
                            // detekt TooGenericExceptionCaught: whatever the copy throws (IOException, a Keystore or
                            // EncryptedFile failure), the rollback is the same; the throwable is rethrown untouched.
                            @Suppress("TooGenericExceptionCaught") e: Exception,
                        ) {
                            rollBack(done.mapNotNull { it.outboxFile } + result.outboxFileName)
                            throw e
                        }
                else -> {
                    rollBack(done.mapNotNull { it.outboxFile })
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
     * WebP, so a mislabelled JPEG keeps no GPS EXIF. A GIF (by its bytes, MSGR-5.14-ANDROID) is sent as image/gif
     * without re-encoding, so it stays animated, minus its comment and XMP blocks ([GifSource], MSGR-11.68-ANDROID);
     * it is still encrypted like any attachment, and the type travels only inside the encrypted content document.
     * Known limit: videos and other files are sent as they are. See [PrepareRoute].
     */
    private fun prepare(
        uri: Uri,
        viewOnce: Boolean,
        pickedVideo: Boolean,
    ): PreparedAttachment {
        val source = UriAttachmentSource(app, uri)
        if (pickedVideo) {
            if (!source.contentType.startsWith("video/", ignoreCase = true)) throw IOException("invalid video type")
            val options = AttachmentOptions(expireAfterSendSeconds = AttachmentPointer.VIDEO_MAX_SECONDS)
            return PreparedAttachment(source, options)
        }
        return when (PrepareRoute.of(source.contentType, source.open().use(ImageSignature::of))) {
            PrepareRoute.AsIs -> PreparedAttachment(source, AttachmentOptions())
            PrepareRoute.Gif -> PreparedAttachment(GifSource.of(source), AttachmentOptions(viewOnce))
            PrepareRoute.Sanitize -> {
                val sanitized = ImageSanitizer.sanitize(source::open)
                PreparedAttachment(sanitized, AttachmentOptions(viewOnce, sanitized.width, sanitized.height))
            }
        }
    }

    private companion object {
        const val TAG = "msgr.attachments"

        /** Enough to keep a chat's photos coming in while staying a small, fixed share of IO threads and sockets. */
        const val MAX_PARALLEL_DOWNLOADS = 3
    }
}
