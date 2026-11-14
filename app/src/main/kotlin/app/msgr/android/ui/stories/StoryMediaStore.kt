// androidx.security:security-crypto 1.1.0 deprecates EncryptedFile/MasterKey upstream. A story's attachment is stored
// exactly as MSGR-5.4-ANDROID stores a message's (EncryptedAttachmentStore: an EncryptedFile on the device
// MasterKey), so the deprecation is suppressed for THIS file only, keeping allWarningsAsErrors on everywhere else.
@file:Suppress("DEPRECATION")

package app.msgr.android.ui.stories

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.security.crypto.EncryptedFile
import app.msgr.android.attachments.AttachmentBitmaps
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.StoryFiles
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.core.attachments.AttachmentSink
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** What the stage shows for a story's attachment (MSGR-23.11-ANDROID). */
sealed interface StoryMedia {
    /** Still downloading or decoding: the timer does not run. */
    data object Loading : StoryMedia

    /** A decoded photo, in memory only. */
    class Photo(
        val bitmap: ImageBitmap,
    ) : StoryMedia

    /** A video's decrypted bytes, in memory only (Media3 plays them through a ByteArrayDataSource). */
    class Video(
        val bytes: ByteArray,
    ) : StoryMedia

    /** The download or the digest failed: "Couldn't load this story", then the viewer moves on after 5 s. */
    data object Failed : StoryMedia
}

/** Loads a story's attachment for the stage; the route's test seam. */
fun interface StoryMediaLoader {
    /** [story]'s media (never [StoryMedia.Loading]). Off the main thread inside. */
    suspend fun load(
        context: Context,
        story: StoredStory,
    ): StoryMedia
}

/**
 * A story's attachment at rest (MSGR-23.11-ANDROID): an androidx.security.crypto [EncryptedFile] (AES256_GCM_HKDF_4KB,
 * the device MasterKey, EncryptedAttachmentStore's scheme) at StoryFiles.fileFor's path, so StoryExpiry and the Stories
 * switch delete it with the story and the raw file is never the photo or video. Blocking file I/O.
 */
class StoryMediaStore(
    context: Context,
) {
    private val app = context.applicationContext

    /** Downloaded ciphertext while it is verified and decrypted; always emptied by the downloader. */
    val tempDir: File = File(app.cacheDir, TEMP)

    /** [story]'s encrypted file (which may not exist). */
    fun file(story: StoredStory): File = StoryFiles.fileFor(app, story)

    /** The sink the downloader decrypts [story]'s plaintext into: the encrypted file, replaced on every open. */
    fun sinkFor(story: StoredStory): AttachmentSink = object : AttachmentSink {
        override fun open(
            messageId: String,
            index: Int,
        ): OutputStream {
            val target = file(story)
            target.parentFile?.mkdirs()
            // EncryptedFile refuses to overwrite: a re-download replaces the earlier copy.
            target.delete()
            return encrypted(target).openFileOutput()
        }

        override fun delete(
            messageId: String,
            index: Int,
        ) {
            file(story).delete()
        }
    }

    /** [story]'s plaintext, decrypted as it is read. */
    fun openPlaintext(story: StoredStory): InputStream = encrypted(file(story)).openFileInput()

    /** All of [story]'s plaintext in memory; more than [maxBytes] throws IOException. */
    fun readPlaintext(
        story: StoredStory,
        maxBytes: Long,
    ): ByteArray = openPlaintext(story).use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("story larger than $maxBytes bytes")
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }

    private fun encrypted(file: File): EncryptedFile {
        val scheme = EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
        return EncryptedFile.Builder(app, file, DeviceCredentialStore.masterKey(app), scheme).build()
    }

    private companion object {
        const val TEMP = "stories-download"
        const val BUFFER_BYTES = 64 * 1024
    }
}

/** The production loader: [EncryptedStoryMedia] over MsgrHttp's one client and its object-store leg. */
object ProductionStoryMedia : StoryMediaLoader by EncryptedStoryMedia(MsgrHttp, { MsgrBlobs() })

/**
 * The loader: an attachment not yet on disk is fetched through [StoryMediaFetcher] (MSGR-5.4's downloader over
 * [http] and [blobs]) into [StoryMediaStore]'s EncryptedFile, then a photo is decoded (fit-centre on the stage, longest
 * edge at most [MAX_EDGE]) or a video's bytes are read into memory (at most [MAX_VIDEO_BYTES]). Any failure is
 * [StoryMedia.Failed], logged as its event name only. The transports are the only seam: the instrumented AC5 proof
 * runs this exact code against a relay serving a tampered object.
 */
class EncryptedStoryMedia(
    private val http: HttpTransport,
    private val blobs: () -> BlobTransport,
) : StoryMediaLoader {
    // detekt InjectDispatcher: decrypting and decoding are blocking file work, which belongs on IO.
    @Suppress("InjectDispatcher")
    override suspend fun load(
        context: Context,
        story: StoredStory,
    ): StoryMedia = withContext(Dispatchers.IO) {
        val pointer = story.attachment ?: return@withContext StoryMedia.Failed
        val store = StoryMediaStore(context)
        try {
            if (!store.file(story).isFile) {
                val fetcher = StoryMediaFetcher(http, blobs(), store.tempDir, store.sinkFor(story))
                when (fetcher.fetch(story.authorAci, story.timestamp, pointer)) {
                    StoryMediaOutcome.Ready -> Unit
                    StoryMediaOutcome.DownloadFailed -> return@withContext failed("story_download_failed")
                    StoryMediaOutcome.DecryptFailed -> return@withContext failed("story_decrypt_failed")
                }
            }
            if (StoryViewerRules.isVideo(story)) {
                StoryMedia.Video(store.readPlaintext(story, MAX_VIDEO_BYTES))
            } else {
                AttachmentBitmaps.decode(MAX_EDGE) { store.openPlaintext(story) }
                    ?.let { StoryMedia.Photo(it.asImageBitmap()) }
                    ?: failed("story_decode_failed")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (
            // detekt TooGenericExceptionCaught: any I/O, Keystore or decode failure shows the same note.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(TAG, "story_media_failed", e)
            StoryMedia.Failed
        }
    }

    private fun failed(event: String): StoryMedia {
        MsgrLogger.warn(TAG, event)
        return StoryMedia.Failed
    }

    private companion object {
        const val TAG = "msgr.stories"
        const val MAX_EDGE = 2048
        const val MAX_VIDEO_BYTES = 64L * 1024 * 1024
    }
}
