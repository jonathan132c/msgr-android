package app.msgr.core.messaging

import app.msgr.core.content.LinkPreview
import app.msgr.core.conversation.LinkPreviews

/**
 * How a text's link preview (MSGR-5.12-ANDROID) moves between the content document ([LinkPreview]) and a stored row
 * ([StoredLinkPreview]): the thumbnail pointer becomes one more [StoredAttachment] of the text row, so the MSGR-5.4
 * attachment lifecycle — Pending download from the relay (digest checked before decrypt), Ready, Failed, the expiry
 * job's files-then-rows delete — applies to it unchanged, and the preview row only remembers which index it is.
 */
object LinkPreviewRows {
    /**
     * [row] carrying [preview]: its metadata as [MessageRow.linkPreview] and its thumbnail, when it has one, appended
     * to [MessageRow.attachments] in [imageState] (Pending on receive; Ready when this device holds the local copy),
     * with [outboxFile] naming the sender's encrypted upload file to delete once the send is over.
     */
    fun attach(
        row: MessageRow,
        preview: LinkPreview,
        imageState: AttachmentState,
        outboxFile: String? = null,
    ): MessageRow {
        val index = (row.attachments.maxOfOrNull { it.index } ?: -1) + 1
        val image = preview.image?.let { StoredAttachment(index, it, imageState, outboxFile) }
        return row.copy(
            attachments = row.attachments + listOfNotNull(image),
            linkPreview = StoredLinkPreview(preview.url, preview.title, preview.description, image?.index),
        )
    }

    /** [row]'s preview as the document sends it — every attempt and retry sends the identical preview. */
    fun content(row: MessageRow): LinkPreview? {
        val stored = row.linkPreview ?: return null
        val image = stored.imageIndex?.let { index -> row.attachments.firstOrNull { it.index == index }?.pointer }
        return LinkPreview(stored.url, stored.title, stored.description, image)
    }

    /** [row]'s thumbnail attachment, or null when its preview has none (or it has no preview). */
    fun image(row: MessageRow): StoredAttachment? {
        val index = row.linkPreview?.imageIndex ?: return null
        return row.attachments.firstOrNull { it.index == index }
    }

    /**
     * [row]'s own attachments, without its preview thumbnail: what the secure backup archives (MSGR-9.2 contract,
     * unchanged — previews are not archived, so a restored text renders without its card).
     */
    fun withoutPreviewImage(row: MessageRow): List<StoredAttachment> {
        val index = row.linkPreview?.imageIndex ?: return row.attachments
        return row.attachments.filter { it.index != index }
    }

    /**
     * The receive-side gate: [preview] when its url is exactly one of [body]'s links ([LinkPreviews.matchesBody]),
     * else null — a card for a site the text never names is dropped before anything is stored or downloaded.
     */
    fun accepted(
        body: String,
        preview: LinkPreview?,
    ): LinkPreview? = preview?.takeIf { LinkPreviews.matchesBody(body, it.url) }
}
