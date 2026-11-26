package app.msgr.core.stories

import app.msgr.core.log.Logger
import app.msgr.core.messaging.StoryQuoteExcerpts

/**
 * Story expiry (MSGR-23.2-ANDROID), on an injected [clock] like the message ExpiryWorker: [runOnce] deletes every
 * story whose min(timestamp, received) + 24 h has come (gone AT expiresAt, kept one millisecond before), then hands
 * the deleted rows to [deleteFiles] so any downloaded attachment file goes with them, and returns when the next one
 * is due. :app runs it at app start, when the Stories tab opens and on a timer set for that due time.
 *
 * [clear] is the OTHER deletion — Privacy's Stories switch turned off — which removes every story whatever its age.
 *
 * MSGR-23.5-ANDROID: both also null the story text a reply's quote copied ([quotes]): [runOnce] every quote expired
 * at the same now, [clear] every quote — so a story's excerpt never outlives the story in msgr.db.
 */
class StoryExpiry(
    private val store: StoryStore,
    private val quotes: StoryQuoteExcerpts,
    private val clock: () -> Long,
    private val deleteFiles: (List<StoredStory>) -> Unit = {},
    private val logger: Logger? = null,
) {
    /** Deletes the stories expired at the clock's now; returns the soonest remaining expiresAt, or null for none. */
    fun runOnce(): Long? {
        val now = clock()
        val gone = store.deleteExpired(now)
        if (gone.isNotEmpty()) {
            deleteFiles(gone)
            logger?.info(TAG, "stories_expired")
        }
        if (quotes.scrubExcerpts(now) > 0) logger?.info(TAG, "story_quote_excerpts_expired")
        return store.nextExpiry()
    }

    /** Deletes every stored story and its files, and every quote's excerpt (the Stories switch turned off). */
    fun clear() {
        val gone = store.deleteAll()
        if (gone.isNotEmpty()) deleteFiles(gone)
        quotes.scrubExcerpts(null)
        logger?.info(TAG, "stories_cleared")
    }

    private companion object {
        const val TAG = "msgr.stories"
    }
}
