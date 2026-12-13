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
 * the camera closes ([delete]); whatever a killed process left is swept at every process start ([sweepStale]). A video
 * (MSGR-31.5-ANDROID) is recorded into [videoTemp] and sealed into its own EncryptedFile by [sealVideo].
 *
 * Blocking file I/O: call it off the main thread.
 */
// detekt TooManyFunctions: one store, photos and (MSGR-31.5) videos share its directory, key and sweep.
@Suppress("TooManyFunctions")
class CaptureStore(
    context: Context,
) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, DIR)
    private val tempDir = File(app.noBackupFilesDir, VIDEO_TEMP_DIR)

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

    /**
     * Where the recorder writes video [id] while it records (MSGR-31.5-ANDROID): noBackupFilesDir/[VIDEO_TEMP_DIR].
     * CameraX's Recorder finalizes an MP4 through MediaMuxer, which needs a seekable file, so it cannot write into an
     * EncryptedFile stream or a pipe. This is the one short-lived plaintext file of a clip, VoiceRecorder's rec.tmp
     * precedent (MSGR-11.22): app-private, never backed up, sealed into the encrypted store by [sealVideo] and deleted
     * the moment the recording finalizes, and swept at process start if a killed process left it. A path only: the
     * directory is created off the main thread by [prepareVideoTemp] before the camera's controls exist.
     */
    fun videoTemp(id: String): File {
        require(ID.matches(id)) { "bad capture id" }
        return File(tempDir, "$id.mp4")
    }

    /**
     * Copies the finished clip at [temp] into capture [id]'s EncryptedFile (marked as a video), streaming and capped at
     * [maxBytes], then deletes [temp] whatever happens. Over the cap, the partial capture is deleted and IOException
     * thrown.
     */
    fun sealVideo(
        id: String,
        temp: File,
        maxBytes: Long = VIDEO_MAX_BYTES,
    ) {
        val target = file(id, VIDEO_SUFFIX)
        try {
            dir.mkdirs()
            target.delete()
            temp.inputStream().use { input ->
                encrypted(target).openFileOutput().use { input.copyCapped(it, maxBytes) }
            }
        } catch (e: IOException) {
            target.delete()
            throw e
        } finally {
            temp.delete()
        }
    }

    /** True when capture [id] is a video (its review shows the clip, not a decoded photo). */
    fun isVideo(id: String): Boolean = ID.matches(id) && file(id, VIDEO_SUFFIX).isFile

    /** Capture [id]'s video, decrypted as a stream (the review's playback reads it; MSGR-31.7 sends it). */
    fun openVideo(id: String): InputStream = encrypted(file(id, VIDEO_SUFFIX)).openFileInput()

    /**
     * Where the send's re-mux writes video [id]'s stripped copy (MSGR-31.19-ANDROID):
     * noBackupFilesDir/[VIDEO_TEMP_DIR]/<id>.send.mp4. MediaMuxer needs a seekable file, so this is the THIRD
     * short-lived plaintext exception (CLAUDE.md's Key Invariants): app-private, never backed up, sealed back into the
     * capture's EncryptedFile by [sealVideo] and deleted at once whatever happens, and swept at process start like
     * [videoTemp]. Its input is never a plaintext file: the remux reads the capture through a decrypting stream. A
     * path only; [prepareVideoTemp] makes the directory.
     */
    fun sendTemp(id: String): File {
        require(ID.matches(id)) { "bad capture id" }
        return File(tempDir, "$id$SEND_SUFFIX")
    }

    /** Replaces photo [id] with [bytes] (the re-encoded, metadata-free JPEG); the old bytes are gone with the file. */
    fun replacePhoto(
        id: String,
        bytes: ByteArray,
    ) {
        open(id).use { it.write(bytes) }
    }

    /** The plaintext size of video [id], counted by one streaming read (EncryptedFile stores no length). */
    fun videoSize(id: String): Long = openVideo(id).use { input ->
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
        }
        total
    }

    /** Deletes capture [id] (discard, close, or a failed capture); an id that names no capture is nothing to delete. */
    fun delete(id: String) {
        if (!ID.matches(id)) return
        File(dir, id).delete()
        File(dir, "$id$VIDEO_SUFFIX").delete()
        File(tempDir, "$id.mp4").delete()
        File(tempDir, "$id$SEND_SUFFIX").delete()
    }

    /** Capture [id]'s file: the photo's, or with [suffix] [VIDEO_SUFFIX] the video's. */
    private fun file(
        id: String,
        suffix: String = "",
    ): File {
        require(ID.matches(id)) { "bad capture id" }
        return File(dir, "$id$suffix")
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

        /**
         * The largest video sealed into the store: 100 MiB, the relay's attachment cap (MSGR-31.5-ANDROID). A clip
         * within VideoSpec (60 s at 10 Mbit/s, about 75 MiB) fits with room for audio and the container.
         */
        const val VIDEO_MAX_BYTES = 100L * 1024 * 1024

        /** A video capture's file is "<id>.video" beside the photos, so the review can tell the two apart. */
        const val VIDEO_SUFFIX = ".video"

        /** The recorder's short-lived plaintext output, under noBackupFilesDir (see [CaptureStore.videoTemp]). */
        const val VIDEO_TEMP_DIR = "captures-rec"

        /** The send's re-mux output beside the recorder's, "<id>.send.mp4" (MSGR-31.19-ANDROID). */
        const val SEND_SUFFIX = ".send.mp4"
        private const val BUFFER_BYTES = 64 * 1024
        private val ID = Regex("[0-9a-f-]{36}")

        /**
         * Deletes every capture a killed process left (MSGR-31.3-ANDROID). Call once at process start, before any
         * camera screen exists: no capture can be pending yet, so whatever is there is stale.
         */
        fun sweepStale(context: Context) {
            val app = context.applicationContext
            val deleted = sweepStale(File(app.cacheDir, DIR)) + sweepStale(File(app.noBackupFilesDir, VIDEO_TEMP_DIR))
            if (deleted > 0) MsgrLogger.info(TAG, "capture_stale_deleted")
        }

        /** Creates [videoTemp]'s directory, so the recorder can write into it. Blocking I/O: off the main thread. */
        fun prepareVideoTemp(context: Context) {
            File(context.applicationContext.noBackupFilesDir, VIDEO_TEMP_DIR).mkdirs()
        }

        /**
         * Deletes every file under [dir] by listing it, never by decrypting (an undecryptable leftover goes too);
         * returns how many went. A missing or empty directory is nothing to do. The JVM-testable half of the sweep.
         */
        internal fun sweepStale(dir: File): Int = dir.listFiles().orEmpty().count { it.deleteRecursively() }

        /** Copies this stream into [out], throwing IOException once more than [maxBytes] have passed. */
        internal fun InputStream.copyCapped(
            out: OutputStream,
            maxBytes: Long,
        ) {
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("capture larger than $maxBytes bytes")
                out.write(buffer, 0, read)
            }
        }

        private fun InputStream.readCapped(maxBytes: Long): ByteArray = ByteArrayOutputStream()
            .also { copyCapped(it, maxBytes) }
            .toByteArray()
    }
}
