package app.msgr.android.profile

/**
 * Contacts' decoded avatars in memory (MSGR-2.14-ANDROID), shared by the chat list and the conversation header, keyed
 * by account AND the avatar's version (ProfileDao.avatarVersions: when its file was replaced). EncryptedAvatarStore
 * keeps one file per account under a constant name, so a cache keyed on the account alone would keep showing the old
 * picture after a refetch replaced the file (the stale
 * decoded-bitmap lesson of MSGR-11.43's DecodedPhotos): a newer [version] decodes anew and drops the older bitmap, and
 * a decode of an older version that finishes late never replaces a newer one. Plain Kotlin with the bitmap type a
 * parameter, so the keying rules unit-test on the JVM; bounded to [capacity] accounts, least recently used out first.
 */
class ContactAvatars<T : Any>(
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    private class Entry<T>(
        val version: Long,
        val bitmap: T,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(capacity, LOAD_FACTOR, true)

    /** [aci]'s avatar at [version] if it is cached, without decoding. */
    fun peek(
        aci: String,
        version: Long,
    ): T? = synchronized(lock) { entries[aci]?.takeIf { it.version == version }?.bitmap }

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
                entries[aci] = Entry(version, decoded)
                while (entries.size > capacity) entries.remove(entries.keys.first())
            }
        }
    }

    /** Drops every avatar (tests start each case cold). */
    fun evictAll() {
        synchronized(lock) { entries.clear() }
    }

    /** The cache's size limit. */
    companion object {
        /** Accounts kept decoded: a chat list's worth of 512 px tiles. */
        const val DEFAULT_CAPACITY = 64
        private const val LOAD_FACTOR = 0.75f
    }
}
