package app.msgr.core.messaging

/**
 * The view-once consumption rule (MSGR-31.20-ANDROID), pure so the open-once contract is JVM-tested on the real stores:
 * a received view-once photo opens only while it is [AttachmentState.Ready], and its close consumes it exactly once —
 * the decrypted files go, then the row reads [AttachmentState.Viewed] ("Photo viewed") for good. A Pending or Failed
 * photo (the download or the decrypt did not go) is never openable and never consumed, so a retry can still deliver it.
 */
object ViewOnce {
    /** True when [row] is a view-once photo from someone else whose bytes are on this device and not yet consumed. */
    fun openable(
        row: MessageRow,
        selfAci: String,
    ): Boolean = row.senderAci != selfAci && isReady(row)

    private fun isReady(row: MessageRow?): Boolean {
        val first = row?.attachments?.firstOrNull { it.index == 0 }
        return row?.kind == MessageKind.ViewOnce && first?.state == AttachmentState.Ready
    }

    /**
     * Consumes message [messageId] after its viewer closed: [deleteFiles] drops the decrypted files, then the row is
     * set to Viewed. Returns false and changes nothing for a row that is not a view-once photo or is not Ready
     * (already Viewed, still Pending, Failed, or gone), so a second close cannot undo or repeat anything.
     */
    fun consume(
        messages: MessageStore,
        deleteFiles: (messageId: String) -> Unit,
        messageId: String,
    ): Boolean {
        if (!isReady(messages.message(messageId))) return false
        deleteFiles(messageId)
        return messages.setAttachmentState(messageId, 0, AttachmentState.Viewed)
    }
}
