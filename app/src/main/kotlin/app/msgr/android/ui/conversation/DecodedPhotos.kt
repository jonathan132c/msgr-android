package app.msgr.android.ui.conversation

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap

/**
 * The conversation screen's decoded-photo cache, shared by the thumbnails and the image viewer (MSGR-11.22-ANDROID,
 * MSGR-5.8-ANDROID), keyed by [ImageViewerState.key].
 *
 * MSGR-11.43-ANDROID: a photo whose message is gone is [forget]-ed: removed, and remembered so that a decode still
 * running for it (the viewer's or a thumbnail's, on IO, whether or not its caller was cancelled) can never [put] its
 * plaintext back. The check and the put happen under one lock with the removal, so they are ordered whatever thread
 * each runs on. Any other put still warms the cache, so a plain close of the viewer mid-decode keeps its photo.
 */
internal class DecodedPhotos(
    private val cache: LruCache<String, ImageBitmap>,
) {
    private val lock = Any()
    private val gone = HashSet<String>()

    fun get(key: String): ImageBitmap? = cache.get(key)

    /** Caches [bitmap] under [key] unless its message is gone; returns whether it was cached. */
    fun put(
        key: String,
        bitmap: ImageBitmap,
    ): Boolean = synchronized(lock) {
        if (key in gone) return false
        cache.put(key, bitmap)
        true
    }

    /** Drops [key]'s photo; a later decode may cache it again (the message still exists). */
    fun remove(key: String) {
        cache.remove(key)
    }

    /** [key]'s message is gone: drops its photo and refuses every later put of it. */
    fun forget(key: String) {
        synchronized(lock) {
            gone += key
            cache.remove(key)
        }
    }

    fun evictAll() {
        cache.evictAll()
    }
}
