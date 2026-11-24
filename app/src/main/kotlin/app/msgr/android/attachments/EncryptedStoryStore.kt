// Same deliberate EncryptedFile storage as EncryptedAttachmentStore (MSGR-5.4-ANDROID).
@file:Suppress("DEPRECATION")

package app.msgr.android.attachments

import android.content.Context
import androidx.security.crypto.EncryptedFile
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.StoryFiles
import app.msgr.core.stories.StoredStory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Story plaintext is re-encrypted directly into Keystore-backed files, never a plaintext media temp file. */
class EncryptedStoryStore(context: Context) {
    private val app = context.applicationContext
    private val pending = File(StoryFiles.dir(app), ".pending")

    /** Ciphertext-only downloads; the pointer downloader removes each one in its finally block. */
    val tempDir: File = File(app.cacheDir, "story-download")

    fun exists(story: StoredStory): Boolean = StoryFiles.fileFor(app, story).isFile

    /** Decode images in memory or stream video to the decoder; the caller closes this stream. */
    fun openPlaintext(story: StoredStory): InputStream = encrypted(StoryFiles.fileFor(app, story)).openFileInput()

    /** A unique encrypted staging file, retaining the FINAL basename (EncryptedFile's associated data). */
    fun stage(story: StoredStory): Stage {
        val target = StoryFiles.fileFor(app, story)
        val directory = File(pending, UUID.randomUUID().toString()).also { it.mkdirs() }
        return Stage(File(directory, target.name), target)
    }

    /** Call once on process startup before any download starts, never while another stage is active. */
    fun sweepAbandoned() {
        pending.deleteRecursively()
        tempDir.deleteRecursively()
    }

    private fun encrypted(file: File): EncryptedFile = EncryptedFile.Builder(
        app,
        file,
        DeviceCredentialStore.masterKey(app),
        EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB,
    ).build()

    /** Publication runs with the database validity check on its single writer; bulk encryption stays off it. */
    inner class Stage internal constructor(private val staged: File, private val target: File) : AutoCloseable {
        fun open(): OutputStream = encrypted(staged).openFileOutput()

        fun delete() {
            staged.delete()
        }

        fun publish() {
            target.parentFile?.mkdirs()
            if (!target.isFile && !staged.renameTo(target)) throw IOException("story publication failed")
        }

        override fun close() {
            staged.parentFile?.deleteRecursively()
        }
    }
}
