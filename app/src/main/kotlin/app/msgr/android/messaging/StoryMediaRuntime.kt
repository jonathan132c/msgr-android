package app.msgr.android.messaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.msgr.android.attachments.EncryptedStoryStore
import app.msgr.android.attachments.StoryPhotoBytes
import app.msgr.android.db.MsgrDb
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.core.attachments.AttachmentPointerDownloader
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.attachments.PointerDownload
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Verified download and atomic publication against expiry/Privacy deletion, without a message/attachment row. */
object StoryMediaRuntime {
    // A flag rather than a cached store, so no Context-holding object sits in a static field.
    private var swept = false

    /** No disk work, so safe in composition; holds only the application Context. */
    fun store(context: Context): EncryptedStoryStore = EncryptedStoryStore(context)

    internal fun stage(store: EncryptedStoryStore, story: StoredStory): EncryptedStoryStore.Stage {
        sweepOnce(store)
        return store.stage(story)
    }

    /** Blocking; called on IO. Abandoned staging is swept once per process, before its first load. */
    @Synchronized
    private fun sweepOnce(store: EncryptedStoryStore) {
        if (!swept) {
            store.sweepAbandoned()
            swept = true
        }
    }

    /**
     * Network and encryption run on IO. The final check + rename do not suspend between the row read and rename,
     * and share the DAO's writer: deletion before publication refuses it; deletion after it sweeps the published file.
     */
    @Suppress("InjectDispatcher", "LongParameterList") // IO file/network leg and replaceable real transports/clock.
    suspend fun load(
        context: Context,
        db: MsgrDb,
        story: StoredStory,
        clock: () -> Long = System::currentTimeMillis,
        http: HttpTransport = MsgrHttp,
        blobs: BlobTransport = MsgrBlobs(),
    ): PointerDownload = withContext(Dispatchers.IO) {
        val store = store(context).also(::sweepOnce)
        val allowed = withContext(MsgrDb.dispatcher) { permitted(db, story, clock()) }
        if (!allowed) return@withContext PointerDownload.Refused
        if (store.exists(story)) return@withContext PointerDownload.Ready
        val pointer = story.attachment ?: return@withContext PointerDownload.Refused
        store.stage(story).use { stage ->
            val result = AttachmentPointerDownloader(http, blobs, store.tempDir)
                .download(pointer, stage::open, stage::delete)
            currentCoroutineContext().ensureActive()
            if (result != PointerDownload.Ready) return@withContext result
            withContext(MsgrDb.dispatcher) {
                // Settings reads stay on this writer too; first() returns without a dispatch when already on it.
                if (permitted(db, story, clock())) {
                    currentCoroutineContext().ensureActive()
                    stage.publish()
                    PointerDownload.Ready
                } else {
                    PointerDownload.Refused
                }
            }
        }
    }

    private suspend fun permitted(db: MsgrDb, story: StoredStory, now: Long): Boolean = db.privacy.stories.first() &&
        StoryRules.isLive(story, now) &&
        db.stories.find(story.authorAci, story.timestamp)?.let { it.attachment == story.attachment } == true

    /**
     * The file is decrypted ONCE into memory (never a plaintext file), capped at [StoryPhotoBytes.MAX_BYTES]: a
     * photo whose pointer claims more, or whose plaintext runs past it, is null ("Couldn't load this story") before
     * it is buffered. Bounds and pixels are both decoded from those bytes, large photos sampled down to [MAX_EDGE];
     * running out of memory anywhere in the read or the decode is null too, as guarded() catches only Exception.
     */
    fun photo(store: EncryptedStoryStore, story: StoredStory): Bitmap? = try {
        story.attachment?.size?.takeIf { it <= StoryPhotoBytes.MAX_BYTES }
            ?.let { size -> store.openPlaintext(story).use { StoryPhotoBytes.read(it, expected = size) } }
            ?.let(::decode)
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun decode(plaintext: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().also { it.inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > MAX_EDGE || bounds.outHeight / sample > MAX_EDGE) sample *= SAMPLE_STEP
        val options = BitmapFactory.Options().also { it.inSampleSize = sample }
        return BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size, options)
    }

    private const val MAX_EDGE = 2048
    private const val SAMPLE_STEP = 2
}
