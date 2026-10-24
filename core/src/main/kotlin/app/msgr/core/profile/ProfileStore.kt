package app.msgr.core.profile

/** This account's own profile as last published: plaintext, kept only inside SQLCipher's msgr.db. */
data class SelfProfile(
    val name: String,
    val about: String,
    /** The avatar object PUT /profile last claimed; null when there is no avatar. */
    val avatarKey: String?,
    /** The local (encrypted) copy of the avatar, when one is cached. */
    val avatarFile: String? = null,
) {
    override fun toString(): String = "SelfProfile(avatar=${avatarKey != null})"
}

/**
 * What this device knows about one contact (MSGR-2.8-ANDROID): the profile key they shared, the profile it opened,
 * the username it was found by, the number discovery matched, and whether this device has shared ITS key with them.
 */
data class ContactProfile(
    val aci: String,
    val profileKey: ProfileKey? = null,
    val name: String? = null,
    val about: String? = null,
    val avatarFile: String? = null,
    val username: String? = null,
    val e164: String? = null,
    val keyShared: Boolean = false,
    /**
     * When the profile was last fetched and opened (contacts.fetched_at), or null before the first; [ProfileRefresh]
     * reads it to decide when a refetch is due, and the decoded-avatar cache keys on it (MSGR-2.14-ANDROID).
     */
    val fetchedAt: Long? = null,
) {
    /** The chat-list title: [ContactTitle]'s one rule. */
    val title: String get() = ContactTitle.of(aci, name, username, e164)

    /** Flags only: a name, number or key never reaches a log line. */
    override fun toString(): String = "ContactProfile(key=${profileKey != null}, name=${name != null})"
}

/**
 * The profile tables (MSGR-2.8-ANDROID; migration 0008: profile_self, contacts) as a blocking seam, so the profile
 * and discovery rules unit-test on the JVM ([InMemoryProfileStore]) while :app keeps them in SQLCipher (ProfileDao).
 * Callers run it off the main thread; :app hops every call onto msgr.db's single-writer dispatcher.
 */
interface ProfileStore {
    /** This account's profile key; generated once, at the first open after registration, and never changed here. */
    fun selfProfileKey(): ProfileKey

    /** This account's profile as last published, or null before the first publish. */
    fun selfProfile(): SelfProfile?

    /** Records what PUT /profile just accepted. */
    fun setSelfProfile(profile: SelfProfile)

    /** What is known about [aci], or null when nothing is. */
    fun contact(aci: String): ContactProfile?

    /** Stores the profile key [aci] shared; returns true when it differs from the stored one (a fetch is due). */
    fun setContactProfileKey(
        aci: String,
        key: ProfileKey,
    ): Boolean

    /** Stores [aci]'s decrypted profile, fetched at [fetchedAt]; [avatarFile] null clears the cached avatar. */
    fun setContactProfile(
        aci: String,
        name: String,
        about: String?,
        avatarFile: String?,
        fetchedAt: Long,
    )

    /** True until this device's profile key has been delivered to [aci] in a sent message. */
    fun needsKeyShare(aci: String): Boolean

    /** A message carrying this device's profile key reached [aci]'s devices. */
    fun markKeyShared(aci: String)

    /** Contact discovery matched [aci] to address-book number [e164] at [at]; stored locally only. */
    fun recordDiscovered(
        aci: String,
        e164: String,
        at: Long,
    )

    /** [aci] was found by [username] (the New-message lookup), the fallback title without a profile key. */
    fun recordUsername(
        aci: String,
        username: String,
    )
}

/** [ProfileStore] in memory: the JVM tests' store, and the shape the SQLCipher one must match. */
// detekt TooManyFunctions: it implements the ProfileStore seam, whose size is the tables' operations.
@Suppress("TooManyFunctions")
class InMemoryProfileStore(
    private val selfKey: ProfileKey = ProfileKey.generate(),
) : ProfileStore {
    private var self: SelfProfile? = null
    private val contacts = linkedMapOf<String, ContactProfile>()

    /** When each contact's profile was last fetched (tests read it). */
    val fetchedAt = mutableMapOf<String, Long>()

    override fun selfProfileKey(): ProfileKey = selfKey

    override fun selfProfile(): SelfProfile? = self

    override fun setSelfProfile(profile: SelfProfile) {
        self = profile
    }

    override fun contact(aci: String): ContactProfile? = contacts[aci]

    override fun setContactProfileKey(
        aci: String,
        key: ProfileKey,
    ): Boolean {
        val before = row(aci)
        contacts[aci] = before.copy(profileKey = key)
        return before.profileKey != key
    }

    override fun setContactProfile(
        aci: String,
        name: String,
        about: String?,
        avatarFile: String?,
        fetchedAt: Long,
    ) {
        contacts[aci] = row(aci).copy(name = name, about = about, avatarFile = avatarFile, fetchedAt = fetchedAt)
        this.fetchedAt[aci] = fetchedAt
    }

    override fun needsKeyShare(aci: String): Boolean = !row(aci).keyShared

    override fun markKeyShared(aci: String) {
        contacts[aci] = row(aci).copy(keyShared = true)
    }

    override fun recordDiscovered(
        aci: String,
        e164: String,
        at: Long,
    ) {
        contacts[aci] = row(aci).copy(e164 = e164)
    }

    override fun recordUsername(
        aci: String,
        username: String,
    ) {
        contacts[aci] = row(aci).copy(username = username)
    }

    private fun row(aci: String): ContactProfile = contacts[aci] ?: ContactProfile(aci)
}
