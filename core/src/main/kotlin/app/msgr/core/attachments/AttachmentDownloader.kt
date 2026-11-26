package app.msgr.core.attachments

import app.msgr.core.log.Logger
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.registration.HttpTransport
import java.io.File

/** Chat adapter over the verified pointer path; transient failures remain Pending for the next trigger. */
@Suppress("LongParameterList") // Existing independent runtime/test collaborators.
class AttachmentDownloader(
    http: HttpTransport,
    blobs: BlobTransport,
    tempDir: File,
    private val sink: AttachmentSink,
    private val setState: (messageId: String, index: Int, state: AttachmentState) -> Unit,
    private val logger: Logger? = null,
    cipher: AttachmentCipher = AttachmentCipher(),
) {
    private val pointers = AttachmentPointerDownloader(http, blobs, tempDir, cipher)

    /** Downloads only Pending attachments, preserving the shipped Ready/Failed/Pending policy. */
    fun download(row: MessageRow): Map<Int, AttachmentState> = row.attachments
        .filter { it.state == AttachmentState.Pending }
        .associate { attachment ->
            val result = pointers.download(
                attachment.pointer,
                open = { sink.open(row.id, attachment.index) },
                delete = { sink.delete(row.id, attachment.index) },
            )
            val state = when (result) {
                PointerDownload.Ready -> AttachmentState.Ready
                PointerDownload.Retryable -> AttachmentState.Pending
                else -> AttachmentState.Failed
            }
            if (state != AttachmentState.Pending) setState(row.id, attachment.index, state)
            if (state == AttachmentState.Failed) logger?.warn("msgr.attachments", "attachment_open_failed")
            attachment.index to state
        }
}
