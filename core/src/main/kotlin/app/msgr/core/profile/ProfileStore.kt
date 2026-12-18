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
 * the username it was found by, the number discovery matched, the name the address book gives that number
 * ([contactName], MSGR-2.11-ANDROID: local only, never uploaded) and whether this device has shared ITS key with them.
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
    val contactName: String? = null,
    /**
     * When the profile was last fetched and opened (contacts.fetched_at), or null before the first; [ProfileRefresh]
     * reads it to decide when a refetch is due (MSGR-2.14-ANDROID); the decoded-avatar cache keys on [avatarAt].
     */
    val fetchedAt: Long? = null,
    /** Which picture [avatarFile] holds: [StoredAvatar.id] (contacts.avatar_id), null when unknown. */
    val avatarId: String? = null,
    /** When [avatarFile] was last replaced: [StoredAvatar.at] (contacts.avatar_at), null when unknown. */
    val avatarAt: Long? = null,
    /**
     * The private nickname this account gave them (MSGR-18.4-ANDROID; :app reads msgr.db's nicknames table with the
     * row), null when none is set; local and synced only to this account's own devices, never archived or logged.
     */
    val nickname: String? = null,
    /**
     * Whether their PRIMARY device allows screenshots (MSGR-33.6-ANDROID): true only when the profile fetch carried a
     * flag that [ProfileFlags.open] read as `screenshotsAllowed: true`. False when absent, unreadable or false; the
     * warning dot shows on true alone (contacts.screenshots_allowed).
     */
    val screenshotsAllowed: Boolean = false,
) {
    /** The cached avatar as [ProfileStore.setContactProfile] takes it, or null when none is cached. */
    val storedAvatar: StoredAvatar? get() = avatarFile?.let { StoredAvatar(it, avatarId, avatarAt) }

    /** The displayed name everywhere: [ContactTitle]'s one rule. */
    val title: String get() = ContactTitle.of(name, username, contactName, nickname)

    /**
     * [title] without the nickname, including the address-book and Unknown fallbacks: the nickname sheet's empty-field
     * preview. Identity copy uses [nicknameIdentityName]; backups separately exclude the address-book name too.
     */
    val titleWithoutNickname: String get() = ContactTitle.of(name, username, contactName)

    /** The known profile name or username for nickname identity copy, absent when neither is known. */
    val nicknameIdentityName: String?
        get() = listOf(name, username).firstOrNull { !it.isNullOrBlank() }?.trim()

    /** Flags only: a name, number or key never reaches a log line. */
    override fun toString(): String = "ContactProfile(key=${profileKey != null}, name=${name != null})"
}

/**
 * A contact's cached avatar (MSGR-2.14-ANDROID): the [file] reference [AvatarCache.put] returned, which picture it is
 * ([id]: the avatar object's URL without its per-GET signature, [ProfileSync.avatarId]) and when the file was last
 * replaced ([at]). A refetch whose avatar has the same [id] keeps all three, so the picture is neither downloaded again
 * nor decoded anew: the decoded-avatar cache keys on [at], falling back to fetchedAt when it is unknown.
 */
data class StoredAvatar(
    val file: String,
    val id: String? = null,
    val at: Long? = null,
) {
    /** Flags only: the file reference and the object path name the account. */
    override fun toString(): String = "StoredAvatar(id=${id != null})"
}

/**
 * The profile tables (MSGR-2.8-ANDROID; migration 0008: profile_self, contacts) as a blocking seam, so the profile
 * and discovery rules unit-test on the JVM ([InMemoryProfileStore]) while :app keeps them in SQLCipher (ProfileDao).
 * Callers run it off the main thread; :app hops every call onto msgr.db's single-writer dispatcher.
 */
// detekt TooManyFunctions: one function per operation on the two tables; splitting the seam would split its stores.
@Suppress("TooManyFunctions")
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

    /**
     * Stores [aci]'s decrypted profile, fetched at [fetchedAt]; [avatar] null clears the cached avatar.
     * [screenshotsAllowed] (MSGR-33.6-ANDROID) is the opened flag of THIS fetch — ProfileSync always passes it, so a
     * profile fetched without a readable flag stores false.
     */
    // detekt LongParameterList: one profile fetch's whole result; grouping it would split the stores' one write.
    @Suppress("LongParameterList")
    fun setContactProfile(
        aci: String,
        name: String,
        about: String?,
        avatar: StoredAvatar?,
        fetchedAt: Long,
        screenshotsAllowed: Boolean = false,
    )

    /** Sets [aci]'s stored screenshot flag; writes only an existing contact row, never creates one. */
    fun setContactScreenshotsAllowed(
        aci: String,
        allowed: Boolean,
    )

    /** True until this device's profile key has been delivered to [aci] in a sent message. */
    fun needsKeyShare(aci: String): Boolean

    /** A message carrying this device's profile key reached [aci]'s devices. */
    fun markKeyShared(aci: String)

    /**
     * Contact discovery matched [aci] to address-book number [e164] at [at]; stored locally only. [contactName] is the
     * name the address book gives that number (MSGR-2.11-ANDROID), or null when it gives none — a null clears an older
     * one, so an entry renamed to no name stops titling the contact. An entry removed from the address book is not
     * matched at all, so this is never called for it: its old name is cleared by [clearContactNamesExcept] once a
     * complete run has been recorded (MSGR-11.62-ANDROID).
     */
    fun recordDiscovered(
        aci: String,
        e164: String,
        contactName: String?,
        at: Long,
    )

    /**
     * A complete discovery run over the whole address book matched exactly [found] (MSGR-11.62-ANDROID): every other
     * contact's address-book name is cleared, so a contact whose entry was deleted from the address book — or whose
     * number no longer matches — stops being titled by it. Only the name goes; the number, username, profile and key
     * are kept. Call it only after a run that read the address book and sent every lookup: a run cut short by the rate
     * limit, or one without READ_CONTACTS, did not see every entry and must not clear anything.
     */
    fun clearContactNamesExcept(found: Set<String>)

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
        avatar: StoredAvatar?,
        fetchedAt: Long,
        screenshotsAllowed: Boolean,
    ) {
        contacts[aci] =
            row(aci).copy(
                name = name,
                about = about,
                avatarFile = avatar?.file,
                avatarId = avatar?.id,
                avatarAt = avatar?.at,
                fetchedAt = fetchedAt,
                screenshotsAllowed = screenshotsAllowed,
            )
        this.fetchedAt[aci] = fetchedAt
    }

    override fun setContactScreenshotsAllowed(
        aci: String,
        allowed: Boolean,
    ) {
        contacts[aci]?.let { contacts[aci] = it.copy(screenshotsAllowed = allowed) }
    }

    override fun needsKeyShare(aci: String): Boolean = !row(aci).keyShared

    override fun markKeyShared(aci: String) {
        contacts[aci] = row(aci).copy(keyShared = true)
    }

    override fun recordDiscovered(
        aci: String,
        e164: String,
        contactName: String?,
        at: Long,
    ) {
        contacts[aci] = row(aci).copy(e164 = e164, contactName = contactName)
    }

    override fun clearContactNamesExcept(found: Set<String>) {
        contacts.replaceAll { aci, row ->
            if (aci in found || row.contactName == null) row else row.copy(contactName = null)
        }
    }

    override fun recordUsername(
        aci: String,
        username: String,
    ) {
        contacts[aci] = row(aci).copy(username = username)
    }

    private fun row(aci: String): ContactProfile = contacts[aci] ?: ContactProfile(aci)
}
