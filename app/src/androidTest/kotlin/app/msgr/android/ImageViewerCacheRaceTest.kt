package app.msgr.android

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.ui.conversation.DecodedPhotos
import app.msgr.android.ui.conversation.ImageLoad
import app.msgr.android.ui.conversation.ImageViewerState
import app.msgr.core.messaging.AttachmentState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-11.43-ANDROID (review nit on MSGR-5.8-ANDROID, ImageViewerState.kt:148): when the open message is deleted or
 * expires, dismiss() cancels the decode and removes the photo from the decoded cache it shares with the thumbnails. A
 * decode already running on IO used to finish anyway and put the plaintext bitmap back, after the removal, so the
 * photo of a deleted message outlived it in memory.
 *
 * The decode is held inside its IO block by a latch (the decode's own signal, never a sleep) while the viewer is
 * dismissed on the main thread, then released; the test waits for the viewer's coroutines to finish before reading
 * the cache. The control case pins that a decode nobody dismissed still fills the shared cache.
 *
 * Review round 1: a plain close() mid-decode still warms the cache (only a dismissed photo is refused), and the
 * thumbnail loader's late put from IO, which dismiss() never cancels, is refused for a dismissed photo too.
 */
@RunWith(AndroidJUnit4::class)
class ImageViewerCacheRaceTest {
    @get:Rule
    val attachments = FreshAttachmentsRule()

    private val decodeStarted = CountDownLatch(1)
    private val releaseDecode = CountDownLatch(1)
    private val cache = LruCache<String, ImageBitmap>(CACHE_ENTRIES)
    private val photos = DecodedPhotos(cache)
    private val viewerJob = Job()
    private val key = ImageViewerState.key(PHOTO, 0)

    private val viewer =
        ImageViewerState(
            scope = CoroutineScope(viewerJob + Dispatchers.Main.immediate),
            runtime = { null },
            decoded = photos,
            store = { EncryptedAttachmentStore(targetContext()) },
            decode = { _, _ ->
                decodeStarted.countDown()
                check(releaseDecode.await(LATCH_LIMIT_SECONDS, TimeUnit.SECONDS)) { "decode was never released" }
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            },
        )

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    /** Opens the viewer on the stored photo and waits until its decode is running on IO. */
    private fun openAndAwaitDecode() {
        storePlaintext(PHOTO, byteArrayOf(1, 2, 3))
        val row = receivedPhoto(PHOTO, storedPhotoPointer(PHOTO, PHOTO_SIZE), AttachmentState.Ready)
        onMain { viewer.open(row, 0) }
        assertTrue("decode started", decodeStarted.await(LATCH_LIMIT_SECONDS, TimeUnit.SECONDS))
    }

    /** Lets the held decode return and waits (bounded) until every viewer coroutine has finished. */
    private fun releaseAndSettle() {
        releaseDecode.countDown()
        runBlocking {
            withTimeout(TimeUnit.SECONDS.toMillis(LATCH_LIMIT_SECONDS)) {
                viewerJob.complete()
                viewerJob.join()
            }
        }
    }

    @Test
    fun aDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache() {
        openAndAwaitDecode()

        // The message is gone from msgr.db: the route syncs null, and dismiss() removes the photo from the cache.
        onMain { viewer.sync(null) }
        releaseAndSettle()

        assertNull("viewer after dismiss", viewer.open)
        assertNull("cached photo after dismiss (was ${cache.get(key)})", cache.get(key))
    }

    @Test
    fun aDecodeNobodyDismissedStillFillsTheSharedCache() {
        openAndAwaitDecode()

        releaseAndSettle()

        val load = viewer.open?.load
        assertTrue("viewer load (was $load)", load is ImageLoad.Ready)
        assertNotNull("cached photo", cache.get(key))
        assertEquals("cached photo is the shown one", (load as ImageLoad.Ready).bitmap, cache.get(key))
    }

    @Test
    fun aDecodeFinishingAfterAPlainCloseStillWarmsTheSharedCache() {
        openAndAwaitDecode()

        // Back or the X: the message still exists, so its finished decode still warms the cache the thumbnails read.
        onMain { viewer.close() }
        releaseAndSettle()

        assertNull("viewer after close", viewer.open)
        assertNotNull("cached photo after a plain close", cache.get(key))
    }

    @Test
    fun aThumbnailDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache() {
        openAndAwaitDecode()
        onMain { viewer.sync(null) }
        releaseAndSettle()

        // AttachmentController.images puts its decode from IO, uncancelled by dismiss(): the same shared cache, key.
        val thumbnail = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
        val accepted = runBlocking { withContext(Dispatchers.IO) { photos.put(key, thumbnail) } }

        assertFalse("late thumbnail put accepted", accepted)
        assertNull("cached photo after a late thumbnail put (was ${cache.get(key)})", cache.get(key))
    }

    @Test
    fun aThumbnailOfAPhotoNobodyDismissedStillFillsTheSharedCache() {
        val thumbnail = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()

        assertTrue("thumbnail put accepted", photos.put(key, thumbnail))
        assertEquals("cached thumbnail", thumbnail, cache.get(key))
    }

    private companion object {
        const val PHOTO = "m-race"
        const val PHOTO_SIZE = 3L
        const val CACHE_ENTRIES = 4
        const val LATCH_LIMIT_SECONDS = 30L
    }
}
