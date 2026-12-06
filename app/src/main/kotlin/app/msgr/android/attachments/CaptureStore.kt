// androidx.security:security-crypto 1.1.0 deprecates EncryptedFile upstream; like EncryptedAttachmentStore, the
// camera's capture cache uses it deliberately (the same MasterKey), so the deprecation is suppressed for THIS file.
@file:Suppress("DEPRECATION")

package app.msgr.android.attachments

import android.content.Context
import androidx.security.crypto.EncryptedFile
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * The camera's captures between the shutter and the send (MSGR-31.3-ANDROID): one androidx.security.crypto
 * [EncryptedFile] per capture under cacheDir/[DIR], on the same Keystore MasterKey as the attachments, so a photo is
 * never plaintext on disk and never reaches MediaStore or shared storage. A capture is deleted when it is discarded or
 * the camera closes ([delete]); whatever a killed process left is swept at every process start ([sweepStale]).
 *
 * Blocking file I/O: call it off the main thread.
 */
class CaptureStore(
    context: Context,
) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, DIR)

    /** A fresh capture id (a random UUID): the review route's argument, never derived from content. */
    fun newId(): String = UUID.randomUUID().toString()

    /** Opens capture [id] for writing; EncryptedFile refuses to overwrite, so an earlier copy is removed first. */
    fun open(id: String): OutputStream {
        val target = file(id)
        dir.mkdirs()
        target.delete()
        return encrypted(target).openFileOutput()
    }

    /** True when capture [id] is stored. */
    fun exists(id: String): Boolean = file(id).isFile

    /**
     * All of capture [id], decrypted into memory for the review screen; more than [maxBytes] throws IOException
     * instead of growing the buffer until the heap runs out (a picked photo's size is the provider's to choose).
     */
    fun read(
        id: String,
        maxBytes: Long = MAX_BYTES,
    ): ByteArray = encrypted(file(id)).openFileInput().use { it.readCapped(maxBytes) }

    /** Copies [input] (a photo picked from the system Photo Picker) into capture [id], capped at [maxBytes]. */
    fun copyIn(
        id: String,
        input: InputStream,
        maxBytes: Long = MAX_BYTES,
    ) {
        val bytes = input.readCapped(maxBytes)
        open(id).use { it.write(bytes) }
    }

    /** Deletes capture [id] (discard, close, or a failed capture); an id that names no capture is nothing to delete. */
    fun delete(id: String) {
        if (ID.matches(id)) File(dir, id).delete()
    }

    private fun file(id: String): File {
        require(ID.matches(id)) { "bad capture id" }
        return File(dir, id)
    }

    private fun encrypted(file: File): EncryptedFile {
        val scheme = EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
        return EncryptedFile.Builder(app, file, DeviceCredentialStore.masterKey(app), scheme).build()
    }

    /** The capture directory's one location, and the process-start sweep of what a killed process left there. */
    companion object {
        private const val TAG = "msgr.camera"

        /** The directory under cacheDir: app-private, excluded from backups like every app file. */
        const val DIR = "captures"

        /** The largest capture read back or copied in: 16 MiB, the photo cap the viewer already uses. */
        const val MAX_BYTES = 16L * 1024 * 1024
        private const val BUFFER_BYTES = 64 * 1024
        private val ID = Regex("[0-9a-f-]{36}")

        /**
         * Deletes every capture a killed process left (MSGR-31.3-ANDROID). Call once at process start, before any
         * camera screen exists: no capture can be pending yet, so whatever is there is stale.
         */
        fun sweepStale(context: Context) {
            val deleted = sweepStale(File(context.applicationContext.cacheDir, DIR))
            if (deleted > 0) MsgrLogger.info(TAG, "capture_stale_deleted")
        }

        /**
         * Deletes every file under [dir] by listing it, never by decrypting (an undecryptable leftover goes too);
         * returns how many went. A missing or empty directory is nothing to do. The JVM-testable half of the sweep.
         */
        internal fun sweepStale(dir: File): Int = dir.listFiles().orEmpty().count { it.deleteRecursively() }

        private fun InputStream.readCapped(maxBytes: Long): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("capture larger than $maxBytes bytes")
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }
}
