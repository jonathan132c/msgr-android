package app.msgr.core.conversation

/**
 * Each conversation's chat background (MSGR-29.1-ANDROID): the photo the user picked, as already re-encoded image
 * bytes, keyed by conversation id — a blocking seam so the per-conversation rule unit-tests on the JVM
 * ([InMemoryChatBackgroundStore]) while :app keeps the bytes inside SQLCipher (SqlChatBackgroundStore, msgr.db's
 * `conversation_backgrounds` table). Callers run it off the main thread. Local only: never sent, never archived.
 *
 * One conversation's background never applies to another; no row means the default background.
 */
interface ChatBackgroundStore {
    /** [conversationId]'s background image bytes, or null when it shows the default background. */
    fun background(conversationId: String): ByteArray?

    /**
     * Makes [image] [conversationId]'s background, replacing any earlier one, recorded as set at [setAt] (ms). Refuses
     * (IllegalArgumentException) an empty image or one over [MAX_IMAGE_BYTES], so a stored row always reads back.
     */
    fun set(
        conversationId: String,
        image: ByteArray,
        setAt: Long,
    )

    /** Restores [conversationId]'s default background; true when a background was set. */
    fun remove(conversationId: String): Boolean

    /** The size bound every store enforces. */
    companion object {
        /**
         * The largest image a store keeps: 1 MiB, half of Android's 2 MiB CursorWindow, so the SQLCipher row always
         * reads back in one piece. :app downscales and re-encodes a picked photo well under it.
         */
        const val MAX_IMAGE_BYTES = 1 shl 20

        /** Throws when [image] is empty or larger than [MAX_IMAGE_BYTES]; the shared refusal of every store. */
        fun requireStorable(image: ByteArray) {
            require(image.isNotEmpty() && image.size <= MAX_IMAGE_BYTES) {
                "chat background of ${image.size} bytes is outside 1..$MAX_IMAGE_BYTES"
            }
        }
    }
}

/** [ChatBackgroundStore] in memory: the JVM tests' store, and the shape the SQLCipher one must match. */
class InMemoryChatBackgroundStore : ChatBackgroundStore {
    private val rows = linkedMapOf<String, ByteArray>()

    override fun background(conversationId: String): ByteArray? = synchronized(rows) { rows[conversationId]?.copyOf() }

    override fun set(
        conversationId: String,
        image: ByteArray,
        setAt: Long,
    ) {
        ChatBackgroundStore.requireStorable(image)
        synchronized(rows) { rows[conversationId] = image.copyOf() }
    }

    override fun remove(conversationId: String): Boolean = synchronized(rows) { rows.remove(conversationId) != null }
}
