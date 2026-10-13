package app.msgr.android.attachments

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.msgr.core.attachments.AttachmentSource
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * A file the user picked (MSGR-5.4-ANDROID: PickVisualMedia or OpenDocument, so no storage permission): its size and
 * display name from the provider's OpenableColumns, its MIME type from the ContentResolver. A provider that does not
 * report a size gives -1, and the uploader then counts the bytes it reads instead. Read once at construction; blocking.
 */
class UriAttachmentSource(
    context: Context,
    private val uri: Uri,
) : AttachmentSource {
    private val resolver = context.applicationContext.contentResolver
    override val size: Long
    override val fileName: String?
    override val contentType: String = resolver.getType(uri) ?: OCTET_STREAM

    init {
        var size = -1L
        var name: String? = null
        val columns = arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME)
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val sizeAt = cursor.getColumnIndex(OpenableColumns.SIZE)
                val nameAt = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (sizeAt >= 0 && !cursor.isNull(sizeAt)) size = cursor.getLong(sizeAt)
                if (nameAt >= 0 && !cursor.isNull(nameAt)) name = cursor.getString(nameAt)
            }
        }
        this.size = size
        this.fileName = name
    }

    override fun open(): InputStream {
        val stream = resolver.openInputStream(uri)
        return stream ?: throw FileNotFoundException("no stream for the picked file")
    }

    /** The MIME type only: the uri and name are the user's. */
    override fun toString(): String = "UriAttachmentSource($contentType)"

    private companion object {
        const val OCTET_STREAM = "application/octet-stream"
    }
}

/** A file this app wrote itself (a voice recording), sent as [contentType] with no file name. */
class FileAttachmentSource(
    private val file: File,
    override val contentType: String,
) : AttachmentSource {
    override val size: Long get() = file.length()
    override val fileName: String? = null

    override fun open(): InputStream = file.inputStream()

    override fun toString(): String = "FileAttachmentSource($contentType)"
}
