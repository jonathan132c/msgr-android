package app.msgr.android.ui.stories

import app.msgr.core.attachments.AttachmentDownloader
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.registration.HttpTransport
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** How fetching a story's attachment ended (MSGR-23.11-ANDROID). Both failures read "Couldn't load this story". */
sealed interface StoryMediaOutcome {
    /** The plaintext is stored (encrypted at rest) and can be shown. */
    data object Ready : StoryMediaOutcome

    /**
     * The object never arrived whole: download-url refused, the blob GET answered non-2xx, no response at all, or the
     * body broke off or ran past what its pointer allows (the GET refused it mid-stream).
     */
    data object DownloadFailed : StoryMediaOutcome

    /**
     * The object arrived but did not open: its digest is not the pointer's (checked BEFORE decrypting, so the sink was
     * never opened), a tag failed, or it was malformed.
     */
    data object DecryptFailed : StoryMediaOutcome
}

/**
 * A story attachment's receive path (MSGR-23.11-ANDROID): MSGR-5.4's :core [AttachmentDownloader] — download-url, the
 * capped object GET, the digest checked BEFORE decrypting, then the plaintext into [sink] (in :app an EncryptedFile at
 * StoryFiles' path, so no plaintext touches disk; StoryExpiry deletes it with the story). A story is never a message
 * row: the downloader sees a synthetic one-attachment row ([rowId]) and its state is kept here, in memory, never in the
 * attachments table. Download and decrypt failures stay distinct ([StoryMediaOutcome]), though the screen shows one
 * note.
 *
 * Blocking; run it off the main thread. Pure JVM, so StoryViewerMediaTest runs it over fakes.
 */
class StoryMediaFetcher(
    private val http: HttpTransport,
    private val blobs: BlobTransport,
    private val tempDir: File,
    private val sink: AttachmentSink,
) {
    /** Downloads, verifies and decrypts [pointer] (the story by [authorAci] at [timestamp]) into the sink. */
    fun fetch(
        authorAci: String,
        timestamp: Long,
        pointer: AttachmentPointer,
    ): StoryMediaOutcome {
        val recording = RecordingBlobs(blobs)
        val row =
            MessageRow(
                id = rowId(authorAci, timestamp),
                conversationId = STORY_CONVERSATION,
                senderAci = authorAci,
                sentAt = timestamp,
                kind = MessageKind.Attachment,
                attachments = listOf(StoredAttachment(0, pointer, AttachmentState.Pending)),
            )
        // The state stays in memory: a story has no attachments row to update.
        val result = AttachmentDownloader(http, recording, tempDir, sink, { _, _, _ -> }).download(row)[0]
        return when {
            result == AttachmentState.Ready -> StoryMediaOutcome.Ready
            recording.received -> StoryMediaOutcome.DecryptFailed
            else -> StoryMediaOutcome.DownloadFailed
        }
    }

    /** Records whether the object GET answered 2xx — what tells a decrypt failure from a download failure. */
    private class RecordingBlobs(
        private val inner: BlobTransport,
    ) : BlobTransport {
        var received = false
            private set

        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int = inner.put(url, headers, contentLength, open)

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int = inner.get(url, sink).also { if (it in HTTP_OK) received = true }
    }

    /** Ids. */
    companion object {
        private val HTTP_OK = 200..299
        private const val STORY_CONVERSATION = "story"

        /** The synthetic row id the downloader and the sink see for a story: "story-<aci>_<timestamp>". */
        fun rowId(
            authorAci: String,
            timestamp: Long,
        ): String = "story-${authorAci}_$timestamp"
    }
}
