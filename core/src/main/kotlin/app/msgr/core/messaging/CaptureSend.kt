package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploadResult
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.AttachmentDelivered
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.log.Logger
import java.util.UUID

/** Posts the capture to My story through MSGR-23.8's story send path, which keeps its own audience. */
fun interface StoryPost {
    /** True when the story was posted to its whole audience. */
    suspend fun post(): Boolean
}

/** How the ONE shared upload of a [CaptureSend] came out. */
enum class CaptureUpload {
    /** Nobody to message (only My story was picked): nothing was uploaded here. */
    NotNeeded,

    /** The ciphertext is in the object store and every picked chat was handed its message. */
    Done,

    /** The capture is over the 100 MiB cap; nothing was sent, not even the story. */
    TooLarge,

    /** The upload did not go through (offline or refused); nothing was sent, not even the story. */
    Failed,
}

/**
 * What a [CaptureSend] came to: how the upload went, what each chat's message came to (in plan order: chats, then
 * contacts) and whether My story was posted. Counts and enums only: no id, name or caption.
 */
data class CaptureSendReport(
    val upload: CaptureUpload,
    val delivered: List<AttachmentDelivered>,
    val story: Boolean,
) {
    /** True when the send went out: every chat row exists (or none was asked for), so the review may close. */
    val enqueued: Boolean get() = upload == CaptureUpload.Done || upload == CaptureUpload.NotNeeded
}

/**
 * MSGR-31.19-ANDROID: the ONE fan-out send of a review-and-send capture. [send] uploads the (already metadata-stripped)
 * [AttachmentSource] ONCE when there is a chat to message, then gives each picked chat its OWN end-to-end encrypted
 * message — the same pointer and caption, a separate ciphertext per chat — through [delivery] (1:1 through the Outbox,
 * a group through the group sender), and only then posts My story through [story]. Every later send option (View once,
 * HD) is meant to route through here.
 *
 * Threading: [send] is blocking-heavy work (the upload, the local copies) and must be called off the main thread; the
 * upload runs OUTSIDE the protocol lock, only the enqueueing runs inside [protocolWork] (a 100 MiB PUT must not hold
 * it). Logs go through [logger] as event names only: never a caption, id, name or byte.
 *
 * The shared encrypted outbox file is handed to [deleteOutboxFile] once, after every chat is enqueued: no chat's row
 * names it (a row naming it would have it deleted once per chat), and nothing reads it after the upload.
 */
// detekt LongParameterList: one seam per collaborator; :app builds it in one place (AttachmentRuntime.sendCapture).
@Suppress("LongParameterList")
class CaptureSend(
    private val uploader: AttachmentUploader,
    private val delivery: AttachmentDelivery,
    /** The direct conversation with a contact's aci, created at [now] when there is none. */
    private val directConversation: (aci: String, now: Long) -> ConversationRow,
    /** Keeps this device's own copy of the media under message [messageId] (the sender opens it from the chat). */
    private val keepCopy: (messageId: String, index: Int, source: AttachmentSource) -> Unit,
    private val deleteOutboxFile: (String) -> Unit,
    /** Drops the local copies kept under [messageId] of a message that was never stored. */
    private val discardLocal: (messageId: String) -> Unit,
    private val story: StoryPost,
    /** Runs the block under the protocol lock (Messaging.protocolWork). */
    private val protocolWork: suspend (() -> Unit) -> Unit,
    private val clock: () -> Long,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val logger: Logger? = null,
) {
    /**
     * Sends [media] (with [options] and an optional [caption]) to everything in [plan]. [enqueued] runs once the send
     * is past the point the screen can close on: every chat's row exists (before My story is posted, which can take
     * long), or — with no chat — the story is posted. It does not run when nothing went out.
     */
    suspend fun send(
        media: AttachmentSource,
        options: AttachmentOptions,
        caption: String?,
        plan: CaptureSendPlan,
        enqueued: () -> Unit = {},
    ): CaptureSendReport {
        val text = caption?.trim()?.takeIf { it.isNotEmpty() }
        val messaged = plan.chats.size + plan.contacts.size
        var upload = CaptureUpload.NotNeeded
        var delivered = emptyList<AttachmentDelivered>()
        if (messaged > 0) {
            val uploaded =
                when (val result = uploader.upload(media, options)) {
                    is AttachmentUploadResult.Uploaded -> result
                    else -> {
                        logger?.warn(TAG, "capture_send_upload_failed")
                        val tooLarge = result == AttachmentUploadResult.TooLarge
                        val failed = if (tooLarge) CaptureUpload.TooLarge else CaptureUpload.Failed
                        return CaptureSendReport(failed, emptyList(), story = false)
                    }
                }
            upload = CaptureUpload.Done
            delivered = fanOut(media, uploaded, text, plan)
            enqueued()
        }
        val posted = plan.story && postStory()
        if (messaged == 0 && posted) enqueued()
        return CaptureSendReport(upload, delivered, posted)
    }

    /** One message per chat over the single [uploaded] pointer; the shared outbox file goes once the loop is over. */
    private suspend fun fanOut(
        media: AttachmentSource,
        uploaded: AttachmentUploadResult.Uploaded,
        caption: String?,
        plan: CaptureSendPlan,
    ): List<AttachmentDelivered> {
        val ids = List(plan.chats.size + plan.contacts.size) { newId() }
        val results = mutableListOf<AttachmentDelivered>()
        try {
            ids.forEach { keepCopy(it, 0, media) }
            protocolWork {
                val now = clock()
                val conversations = plan.chats + plan.contacts.map { directConversation(it.aci, now) }
                conversations.forEachIndexed { index, conversation ->
                    // No outbox file on the row: ONE ciphertext is shared by every chat and deleted below, once.
                    val shared = StoredAttachment(0, uploaded.pointer, AttachmentState.Ready, outboxFile = null)
                    val outcome =
                        delivery.deliver(conversation, MessageKind.Attachment, listOf(shared), caption, ids[index])
                    if (outcome == AttachmentDelivered.Refused) logger?.warn(TAG, "capture_send_refused")
                    results += outcome
                }
            }
        } finally {
            // Chats not reached (a throw mid-loop) have no row: their local copies must not stay behind.
            ids.drop(results.size).forEach(discardLocal)
            deleteOutboxFile(uploaded.outboxFileName)
        }
        return results
    }

    private suspend fun postStory(): Boolean {
        val posted = story.post()
        if (!posted) logger?.warn(TAG, "capture_send_story_failed")
        return posted
    }

    private companion object {
        const val TAG = "msgr.camera"
    }
}
