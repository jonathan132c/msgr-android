package app.msgr.android.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.msgr.core.profile.ContactProfile
import app.msgr.core.profile.ContactTitle
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfileStore
import app.msgr.core.profile.SelfProfile
import app.msgr.core.profile.StoredAvatar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * One discovery match as msgr.db records it (MSGR-2.11-ANDROID): the account, the address-book number it matched and
 * the name the address book gives that number ([contactName], null when it gives none).
 */
data class DiscoveredRecord(
    val aci: String,
    val e164: String,
    val contactName: String? = null,
) {
    /** Flags only: a number or a name never reaches a log line. */
    override fun toString(): String = "DiscoveredRecord(name=${contactName != null})"
}

/**
 * msgr.db's profile tables (migration 0008, MSGR-2.8-ANDROID) as :core's [ProfileStore]: this account's profile key and
 * published profile (profile_self) and what is known about each contact (contacts). Decrypted names, about text,
 * address-book numbers and address-book names (contacts.contact_name, migration 0015, MSGR-2.11-ANDROID) live only
 * here, inside SQLCipher.
 *
 * Blocking, like MessageDao: every [ProfileStore] call must run on [MsgrDb.dispatcher] (Messaging wraps this class with
 * dbHopping); the suspend functions hop there themselves. It is the only writer of both tables and bumps [version] on
 * each write. A change to a contact's name, username, address-book name or number retitles their direct conversation
 * through [conversations] (still the only writer of conversations), so the chat list's title and initials follow
 * [ContactTitle] without the chat row knowing about profiles.
 */
// detekt TooManyFunctions: the ProfileStore seam plus its suspend wrappers; one class keeps one writer.
@Suppress("TooManyFunctions")
class ProfileDao internal constructor(
    private val sql: SupportSQLiteDatabase,
    private val conversations: ConversationDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : ProfileStore {
    private val version = MutableStateFlow(0L)

    /** How many writes this DAO has announced; tests pin that a batch announces once (MSGR-11.24-ANDROID). */
    internal val writes: StateFlow<Long> get() = version

    /** This account's published profile, re-read after every write (the Profile screen). */
    val self: Flow<SelfProfile?> = version.map { withContext(MsgrDb.dispatcher) { selfProfile() } }

    /**
     * Creates this account's profile key when there is none yet (INSERT OR IGNORE, so it is generated exactly once):
     * MsgrDb runs it at every open, which first happens right after registration stored the credential — and gives a
     * pre-2.8 install its key on the first open after the update. Call on [MsgrDb.dispatcher].
     */
    internal fun ensureSelfKeyNow() {
        val key = ProfileKey.generate().bytes()
        sql.execSQL(
            "INSERT OR IGNORE INTO profile_self (id, profile_key, updated_at) VALUES (1, ?, ?)",
            arrayOf<Any?>(key, clock()),
        )
        key.fill(0)
    }

    /** The title [aci]'s direct conversation should carry, or null when nothing is known about them. */
    internal fun titleNow(aci: String): String? = contact(aci)?.title

    /**
     * [titleNow] without the address-book name (MSGR-2.11-ANDROID) or the private nickname (MSGR-18.4-ANDROID): what a
     * secure backup may archive, or null. A nickname is local and synced only to this account's own devices, so an
     * archive never carries it; a restore re-derives the title from this device's tables.
     */
    internal fun archiveTitleNow(aci: String): String? = contact(aci)?.let { ContactTitle.of(it.name, it.username) }

    /**
     * MSGR-18.4-ANDROID: [aci]'s contacts row, created empty when there is none, so a nicknamed account always has one
     * to title it by. Only SqlNicknameStore calls it, inside its write; call on [MsgrDb.dispatcher].
     */
    internal fun ensureRowNow(aci: String) = ensureRow(aci)

    /**
     * MSGR-18.4-ANDROID: [aci]'s nickname changed (SqlNicknameStore wrote it): their direct conversation is retitled by
     * [ContactTitle] and every contact flow re-reads. Call on [MsgrDb.dispatcher], inside the nickname write.
     */
    internal fun retitleNow(aci: String) = retitle(aci)

    override fun selfProfileKey(): ProfileKey {
        val bytes =
            sql.query("SELECT profile_key FROM profile_self WHERE id = 1").use {
                if (it.moveToFirst()) it.getBlob(0) else null
            } ?: run {
                ensureSelfKeyNow()
                sql.query("SELECT profile_key FROM profile_self WHERE id = 1").use {
                    it.moveToFirst()
                    it.getBlob(0)
                }
            }
        return checkNotNull(ProfileKey.of(bytes)) { "stored profile key is not 32 bytes" }
    }

    override fun selfProfile(): SelfProfile? = sql
        .query("SELECT name, about, avatar_key, avatar_file FROM profile_self WHERE id = 1 AND name IS NOT NULL")
        .use { if (it.moveToFirst()) it.toSelf() else null }

    override fun setSelfProfile(profile: SelfProfile) {
        ensureSelfKeyNow()
        sql.execSQL(
            "UPDATE profile_self SET name = ?, about = ?, avatar_key = ?, avatar_file = ?, updated_at = ? WHERE id = 1",
            arrayOf<Any?>(profile.name, profile.about, profile.avatarKey, profile.avatarFile, clock()),
        )
        changed()
    }

    override fun contact(aci: String): ContactProfile? = sql
        .query("$CONTACT_QUERY WHERE c.aci = ?", arrayOf<Any?>(aci))
        .use { if (it.moveToFirst()) it.toContact() else null }

    /**
     * Every contact with a cached avatar and its version (MSGR-2.14-ANDROID): when the avatar file was last replaced
     * (avatar_at, migration 0014), or the profile's fetched_at on a row from before it. Re-read after every write: the
     * chat list's avatars, keyed so a replaced picture is decoded anew rather than served stale, while a refetch that
     * found the same picture keeps the version and so the decoded bitmap.
     */
    val avatarVersions: Flow<Map<String, Long>> =
        version.map { withContext(MsgrDb.dispatcher) { avatarVersionsNow() } }

    /** [avatarVersions]' query; call on [MsgrDb.dispatcher]. */
    internal fun avatarVersionsNow(): Map<String, Long> = sql
        .query(
            "SELECT aci, COALESCE(avatar_at, fetched_at) FROM contacts " +
                "WHERE avatar_file IS NOT NULL AND COALESCE(avatar_at, fetched_at) IS NOT NULL",
        )
        .use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1))
            }
        }

    override fun setContactProfileKey(
        aci: String,
        key: ProfileKey,
    ): Boolean {
        if (contact(aci)?.profileKey == key) return false
        ensureRow(aci)
        val bytes = key.bytes()
        sql.execSQL("UPDATE contacts SET profile_key = ? WHERE aci = ?", arrayOf<Any?>(bytes, aci))
        bytes.fill(0)
        changed()
        return true
    }

    override fun setContactProfile(
        aci: String,
        name: String,
        about: String?,
        avatar: StoredAvatar?,
        fetchedAt: Long,
    ) {
        ensureRow(aci)
        sql.execSQL(
            "UPDATE contacts SET name = ?, about = ?, avatar_file = ?, avatar_id = ?, avatar_at = ?, fetched_at = ? " +
                "WHERE aci = ?",
            arrayOf<Any?>(name, about, avatar?.file, avatar?.id, avatar?.at, fetchedAt, aci),
        )
        retitle(aci)
    }

    override fun needsKeyShare(aci: String): Boolean = contact(aci)?.keyShared != true

    override fun markKeyShared(aci: String) {
        ensureRow(aci)
        sql.execSQL("UPDATE contacts SET key_shared = 1 WHERE aci = ?", arrayOf<Any?>(aci))
        changed()
    }

    override fun recordDiscovered(
        aci: String,
        e164: String,
        contactName: String?,
        at: Long,
    ) {
        writeDiscovered(DiscoveredRecord(aci, e164, contactName), at)
        retitle(aci)
    }

    override fun recordUsername(
        aci: String,
        username: String,
    ) {
        ensureRow(aci)
        sql.execSQL("UPDATE contacts SET username = ? WHERE aci = ?", arrayOf<Any?>(username, aci))
        retitle(aci)
    }

    /** [recordUsername] from the main thread (the New-message lookup). */
    suspend fun recordUsernameAsync(
        aci: String,
        username: String,
    ) = withContext(MsgrDb.dispatcher) { recordUsername(aci, username) }

    override fun clearContactNamesExcept(found: Set<String>) {
        sql.beginTransaction()
        val cleared =
            try {
                clearContactNamesNow(found).also {
                    conversations.retitleDirectsNow(it)
                    sql.setTransactionSuccessful()
                }
            } finally {
                sql.endTransaction()
            }
        if (cleared.isNotEmpty()) changed()
    }

    /**
     * [recordDiscovered] for a whole discovery run, from any thread (MSGR-11.24-ANDROID): every row and the titles they
     * give the direct conversations commit in ONE transaction — a crash or a failure mid-run leaves none of it, and a
     * hundred matches are one commit, not a hundred on the single-writer dispatcher — then [version] and the chat list
     * are bumped once each. Returns each recorded account's title ([ContactTitle]: name, then username, then the
     * address-book name, then number), which Find contacts shows for the match.
     *
     * [complete] (MSGR-11.62-ANDROID) says the run read the whole address book and sent every lookup: then, in the same
     * transaction, [clearContactNamesExcept] drops the address-book name of every contact the run did not match — an
     * entry deleted from the book stops titling its contact, and an emptied book clears every name — and retitles their
     * conversations. A run that was cut short, or that could not read the book, passes false and clears nothing. An
     * incomplete empty run, or a complete one with no name to clear, writes and announces nothing.
     */
    suspend fun recordDiscoveredAsync(
        found: List<DiscoveredRecord>,
        complete: Boolean = false,
    ): Map<String, String> {
        // A block body: ktlint would fold an expression body past detekt's 120-column limit.
        val titles = withContext(MsgrDb.dispatcher) { recordDiscoveredNow(found, clock(), complete) }
        return titles
    }

    /** [recordDiscoveredAsync]'s body; call on [MsgrDb.dispatcher]. */
    internal fun recordDiscoveredNow(
        found: List<DiscoveredRecord>,
        at: Long,
        complete: Boolean = false,
    ): Map<String, String> {
        if (found.isEmpty() && !complete) return emptyMap()
        val titles = LinkedHashMap<String, String>()
        var wrote = false
        sql.beginTransaction()
        try {
            found.forEach { record ->
                writeDiscovered(record, at)
                contact(record.aci)?.let { titles[record.aci] = it.title }
            }
            val cleared = if (complete) clearContactNamesNow(found.mapTo(HashSet()) { it.aci }) else emptyMap()
            wrote = found.isNotEmpty() || cleared.isNotEmpty()
            conversations.retitleDirectsNow(cleared + titles)
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        if (wrote) changed()
        return titles
    }

    /**
     * Clears contacts.contact_name on every row whose aci is not in [keep] (MSGR-11.62-ANDROID) and returns the title
     * each cleared contact now has, for the caller to retitle inside its transaction. Only contact_name is written.
     */
    private fun clearContactNamesNow(keep: Set<String>): Map<String, String> {
        val named =
            sql.query("SELECT aci FROM contacts WHERE contact_name IS NOT NULL").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
        val stale = named.filterNot { it in keep }
        stale.forEach { aci ->
            sql.execSQL("UPDATE contacts SET contact_name = NULL WHERE aci = ?", arrayOf<Any?>(aci))
        }
        return stale.mapNotNull { aci -> contact(aci)?.let { aci to it.title } }.toMap()
    }

    /** This account's published profile, from any thread. */
    suspend fun selfProfileAsync(): SelfProfile? = withContext(MsgrDb.dispatcher) { selfProfile() }

    /** What is known about [aci], from any thread. */
    suspend fun contactAsync(aci: String): ContactProfile? = withContext(MsgrDb.dispatcher) { contact(aci) }

    /**
     * What is known about [aci], re-read after every write (MSGR-18.1-ANDROID): the contact profile's Profile name and
     * Username rows follow a profile fetch that lands while the screen is open.
     */
    fun contactChanges(aci: String): Flow<ContactProfile?> = version.map { contactAsync(aci) }

    /**
     * Every contacts row, from any thread (MSGR-6.4-ANDROID): the Add members picker's discovered contacts (a recorded
     * e164) and the names and usernames its search matches. The numbers stay in memory for the filter only. Rows
     * without an e164 are kept on purpose (MSGR-11.65-ANDROID): Recent chats names a peer through their row (profile
     * name, username) whether or not discovery ever matched their number.
     */
    suspend fun contactsAsync(): List<ContactProfile> = withContext(MsgrDb.dispatcher) { contactsNow() }

    /**
     * [contactsAsync]'s query; call on [MsgrDb.dispatcher]. It reads only the columns the picker uses
     * (MSGR-11.65-ANDROID nit 2): aci, name, username, e164, contact_name and the nickname. The profile key, about
     * text, avatar and fetch times stay in msgr.db and are left at [ContactProfile]'s defaults. [contact] still reads
     * every column.
     *
     * Declined: nit 2's row filter (`WHERE e164 IS NOT NULL`). The same list feeds AddMembersRoute's byAci, which is
     * how Recent chats names a peer (profile name, username) and how search matches their username whether or not
     * discovery matched their number. Dropping rows without an e164 would change those names and results, a behavior
     * change beyond the nits.
     */
    internal fun contactsNow(): List<ContactProfile> = sql
        .query(PICKER_QUERY)
        .use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        ContactProfile(
                            aci = cursor.getString(Pick.ACI),
                            name = cursor.text(Pick.NAME),
                            username = cursor.text(Pick.USERNAME),
                            e164 = cursor.text(Pick.E164),
                            contactName = cursor.text(Pick.CONTACT_NAME),
                            nickname = cursor.text(Pick.NICKNAME),
                        ),
                    )
                }
            }
        }

    private fun ensureRow(aci: String) {
        sql.execSQL("INSERT OR IGNORE INTO contacts (aci) VALUES (?)", arrayOf<Any?>(aci))
    }

    /** The contacts row of one discovery match; the caller retitles and announces. */
    private fun writeDiscovered(
        record: DiscoveredRecord,
        at: Long,
    ) {
        ensureRow(record.aci)
        sql.execSQL(
            "UPDATE contacts SET e164 = ?, contact_name = ?, discovered_at = ? WHERE aci = ?",
            arrayOf<Any?>(record.e164, record.contactName?.trim()?.takeIf { it.isNotEmpty() }, at, record.aci),
        )
    }

    private fun retitle(aci: String) {
        contact(aci)?.let { conversations.retitleDirectNow(aci, it.title) }
        changed()
    }

    private fun changed() = version.update { it + 1 }

    private companion object {
        /**
         * Every contacts column [toContact] reads, in [Col] order, plus (MSGR-18.4-ANDROID) the shown nickname from the
         * nicknames table — a removed one ('') reads as none. Callers append their WHERE on `c`.
         */
        const val CONTACT_QUERY =
            "SELECT c.aci, c.profile_key, c.name, c.about, c.avatar_file, c.username, c.e164, c.key_shared, " +
                "c.fetched_at, c.avatar_id, c.avatar_at, c.contact_name, NULLIF(n.nickname, '') " +
                "FROM contacts c LEFT JOIN nicknames n ON n.peer_aci = c.aci"

        /** [contactsNow]'s narrower read (MSGR-11.65-ANDROID): only the columns the Add members picker uses. */
        const val PICKER_QUERY =
            "SELECT c.aci, c.name, c.username, c.e164, c.contact_name, NULLIF(n.nickname, '') " +
                "FROM contacts c LEFT JOIN nicknames n ON n.peer_aci = c.aci"

        fun Cursor.text(index: Int): String? = if (isNull(index)) null else getString(index)

        fun Cursor.toSelf(): SelfProfile = SelfProfile(
            name = getString(Self.NAME),
            about = text(Self.ABOUT).orEmpty(),
            avatarKey = text(Self.AVATAR_KEY),
            avatarFile = text(Self.AVATAR_FILE),
        )

        fun Cursor.toContact(): ContactProfile = ContactProfile(
            aci = getString(Col.ACI),
            profileKey = if (isNull(Col.KEY)) null else ProfileKey.of(getBlob(Col.KEY)),
            name = text(Col.NAME),
            about = text(Col.ABOUT),
            avatarFile = text(Col.AVATAR_FILE),
            username = text(Col.USERNAME),
            e164 = text(Col.E164),
            keyShared = getInt(Col.KEY_SHARED) != 0,
            fetchedAt = if (isNull(Col.FETCHED_AT)) null else getLong(Col.FETCHED_AT),
            avatarId = text(Col.AVATAR_ID),
            avatarAt = if (isNull(Col.AVATAR_AT)) null else getLong(Col.AVATAR_AT),
            contactName = text(Col.CONTACT_NAME),
            nickname = text(Col.NICKNAME),
        )
    }

    /** Column positions of the profile_self query. */
    private object Self {
        const val NAME = 0
        const val ABOUT = 1
        const val AVATAR_KEY = 2
        const val AVATAR_FILE = 3
    }

    /** Column positions of the contacts query. */
    private object Col {
        const val ACI = 0
        const val KEY = 1
        const val NAME = 2
        const val ABOUT = 3
        const val AVATAR_FILE = 4
        const val USERNAME = 5
        const val E164 = 6
        const val KEY_SHARED = 7
        const val FETCHED_AT = 8
        const val AVATAR_ID = 9
        const val AVATAR_AT = 10
        const val CONTACT_NAME = 11
        const val NICKNAME = 12
    }

    /** Column positions of [contactsNow]'s picker query (MSGR-11.65-ANDROID). */
    private object Pick {
        const val ACI = 0
        const val NAME = 1
        const val USERNAME = 2
        const val E164 = 3
        const val CONTACT_NAME = 4
        const val NICKNAME = 5
    }
}
