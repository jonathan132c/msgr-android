// androidx.security:security-crypto 1.1.0 deprecates EncryptedFile/MasterKey upstream. MSGR-5.4-ANDROID names exactly
// this storage — an EncryptedFile on the same MasterKey as the preferences (DeviceCredentialStore) — so it is used
// deliberately and the deprecation is suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.attachments

import android.content.Context
import androidx.security.crypto.EncryptedFile
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.core.attachments.AttachmentSink
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Attachment plaintext at rest (MSGR-5.4-ANDROID): every attachment this device can show lives in an
 * androidx.security.crypto [EncryptedFile] (AES256_GCM_HKDF_4KB) under filesDir/attachments/<messageId>/<index>,
 * keyed by the SAME Keystore MasterKey as the device's EncryptedSharedPreferences — so the raw file bytes are never
 * the photo.
 * The encrypted uploads waiting to be sent sit in [outboxDir] (ciphertext of the chunked AEAD, never plaintext).
 * Downloads stage their ciphertext in [tempDir] under the cache directory, outside filesDir/attachments.
 *
 * Blocking file I/O: call it off the main thread.
 */
class EncryptedAttachmentStore(
    context: Context,
) : AttachmentSink {
    private val app = context.applicationContext
    private val root = File(app.filesDir, ROOT)

    /** Encrypted uploads, deleted once their message's send is over (Sent or Failed, MSGR-11.22-ANDROID). */
    val outboxDir: File = File(root, OUTBOX)

    /** Downloaded ciphertext while it is verified and decrypted; always emptied by the downloader. */
    val tempDir: File = File(app.cacheDir, TEMP)

    /** Where attachment [index] of [messageId] is stored (the file may not exist). */
    fun file(
        messageId: String,
        index: Int,
    ): File {
        require(messageId.isNotBlank() && !messageId.contains('/') && messageId != OUTBOX) { "bad message id" }
        return File(File(root, messageId), index.toString())
    }

    /** True when attachment [index] of [messageId] is stored. */
    fun exists(
        messageId: String,
        index: Int,
    ): Boolean = file(messageId, index).isFile

    override fun open(
        messageId: String,
        index: Int,
    ): OutputStream {
        val target = file(messageId, index)
        target.parentFile?.mkdirs()
        // EncryptedFile refuses to overwrite: a re-download replaces the earlier copy.
        target.delete()
        return encrypted(target).openFileOutput()
    }

    /** The plaintext of attachment [index] of [messageId], decrypted as it is read. */
    fun openPlaintext(
        messageId: String,
        index: Int,
    ): InputStream = encrypted(file(messageId, index)).openFileInput()

    /**
     * All of attachment [index] of [messageId], decrypted into memory (a voice note). The size is the sender's to
     * choose, so more than [maxBytes] throws IOException instead of growing the buffer until the heap runs out.
     */
    fun readPlaintext(
        messageId: String,
        index: Int,
        maxBytes: Long,
    ): ByteArray = openPlaintext(messageId, index).use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("attachment larger than $maxBytes bytes")
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }

    override fun delete(
        messageId: String,
        index: Int,
    ) {
        val target = file(messageId, index)
        target.delete()
        target.parentFile?.takeIf { it.list().isNullOrEmpty() }?.delete()
    }

    /** Deletes every stored attachment of [messageId] (view-once close, a deleted message). */
    fun deleteMessage(messageId: String) {
        file(messageId, 0).parentFile?.deleteRecursively()
    }

    /** Deletes encrypted upload [name] from [outboxDir]; called once its message's send is over or rolled back. */
    fun deleteOutboxFile(name: String) {
        require(!name.contains('/')) { "bad outbox file name" }
        File(outboxDir, name).delete()
    }

    private fun encrypted(file: File): EncryptedFile {
        val scheme = EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
        return EncryptedFile.Builder(app, file, DeviceCredentialStore.masterKey(app), scheme).build()
    }

    private companion object {
        const val ROOT = "attachments"
        const val OUTBOX = "outbox"
        const val TEMP = "attachments-download"
        const val BUFFER_BYTES = 64 * 1024
    }
}
