package app.msgr.android.profile

/**
 * Contacts' decoded avatars in memory (MSGR-2.14-ANDROID), shared by the chat list and the conversation header, keyed
 * by account AND the avatar's version (ProfileDao.avatarVersions: when its file was replaced). EncryptedAvatarStore
 * keeps one file per account under a constant name, so a cache keyed on the account alone would keep showing the old
 * picture after a refetch replaced the file (the stale
 * decoded-bitmap lesson of MSGR-11.43's DecodedPhotos): a newer [version] decodes anew and drops the older bitmap, and
 * a decode of an older version that finishes late never replaces a newer one. Plain Kotlin with the bitmap type a
 * parameter, so the keying rules unit-test on the JVM.
 *
 * Bounded twice, least recently used out first (MSGR-11.52-ANDROID): to [capacity] accounts and to [maxBytes] of
 * decoded pixels as measured by [sizeOf] — a count alone let 64 full-size tiles hold ~64 MiB. The entry just stored is
 * never evicted, so one picture larger than the whole budget is still served and cached on its own.
 */
class ContactAvatars<T : Any>(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val sizeOf: (T) -> Long,
) {
    private class Entry<T>(
        val version: Long,
        val bitmap: T,
        val bytes: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(capacity, LOAD_FACTOR, true)
    private var totalBytes = 0L

    /** [aci]'s avatar at [version] if it is cached, without decoding. */
    fun peek(
        aci: String,
        version: Long,
    ): T? = synchronized(lock) { entries[aci]?.takeIf { it.version == version }?.bitmap }

    /**
     * [aci]'s cached avatar whatever its version, without decoding (MSGR-11.52-ANDROID): the conversation header's
     * first frame, before msgr.db's avatar versions arrive to name the exact one. The cache holds at most one version
     * per account, and the header reconciles to the authoritative version as soon as the versions flow emits.
     */
    fun peekLatest(aci: String): T? = synchronized(lock) { entries[aci]?.bitmap }

    /**
     * [aci]'s avatar at [version]: the cached one, or [decode]'s (blocking: call it off the main thread), cached unless
     * a newer version arrived meanwhile. Null when [decode] yields nothing — no file, unreadable, not an image — which
     * the screens show as the initials placeholder.
     */
    fun get(
        aci: String,
        version: Long,
        decode: () -> T?,
    ): T? = peek(aci, version) ?: decode()?.also { decoded -> store(aci, version, decoded) }

    /** Caches [decoded] as [aci]'s avatar at [version] unless a newer version is already cached. */
    private fun store(
        aci: String,
        version: Long,
        decoded: T,
    ) {
        synchronized(lock) {
            val current = entries[aci]
            if (current == null || current.version <= version) {
                val entry = Entry(version, decoded, sizeOf(decoded))
                entries.put(aci, entry)?.let { replaced -> totalBytes -= replaced.bytes }
                totalBytes += entry.bytes
                while ((entries.size > capacity || totalBytes > maxBytes) && entries.size > 1) {
                    val eldest = entries.keys.first()
                    entries.remove(eldest)?.let { evicted -> totalBytes -= evicted.bytes }
                }
            }
        }
    }

    /** Drops every avatar (tests start each case cold). */
    fun evictAll() {
        synchronized(lock) {
            entries.clear()
            totalBytes = 0L
        }
    }

    /** The cache's size limits. */
    companion object {
        /** Accounts kept decoded: a chat list's worth of tiles. */
        const val DEFAULT_CAPACITY = 64

        /**
         * Decoded bytes kept: 16 MiB, i.e. [DEFAULT_CAPACITY] display-size tiles — AvatarImage decodes to DISPLAY_EDGE
         * 256 px, which squared at 4 bytes per ARGB_8888 pixel is 256 KiB each — so the byte bound never undercuts the
         * count for avatars decoded that way, and only an unbounded producer's larger bitmaps are trimmed by it.
         */
        const val DEFAULT_MAX_BYTES = 16L * 1024 * 1024
        private const val LOAD_FACTOR = 0.75f
    }
}
