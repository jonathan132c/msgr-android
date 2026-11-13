package app.msgr.core.stories

import app.msgr.core.log.Logger

/**
 * Story expiry (MSGR-23.2-ANDROID), on an injected [clock] like the message ExpiryWorker: [runOnce] deletes every
 * story whose min(timestamp, received) + 24 h has come (gone AT expiresAt, kept one millisecond before), then hands
 * the deleted rows to [deleteFiles] so any downloaded attachment file goes with them, and returns when the next one
 * is due. :app runs it at app start, when the Stories tab opens and on a timer set for that due time.
 *
 * [clear] is the OTHER deletion — Privacy's Stories switch turned off — which removes every story whatever its age.
 */
class StoryExpiry(
    private val store: StoryStore,
    private val clock: () -> Long,
    private val deleteFiles: (List<StoredStory>) -> Unit = {},
    private val logger: Logger? = null,
) {
    /** Deletes the stories expired at the clock's now; returns the soonest remaining expiresAt, or null for none. */
    fun runOnce(): Long? {
        val gone = store.deleteExpired(clock())
        if (gone.isNotEmpty()) {
            deleteFiles(gone)
            logger?.info(TAG, "stories_expired")
        }
        return store.nextExpiry()
    }

    /** Deletes every stored story and its files (the Stories switch turned off). */
    fun clear() {
        val gone = store.deleteAll()
        if (gone.isNotEmpty()) deleteFiles(gone)
        logger?.info(TAG, "stories_cleared")
    }

    private companion object {
        const val TAG = "msgr.stories"
    }
}
