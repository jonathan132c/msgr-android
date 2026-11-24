package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.DiscoveredRecord
import app.msgr.android.db.MsgrDb
import app.msgr.core.profile.ContactTitle
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.SelfProfile
import app.msgr.core.profile.StoredAvatar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * msgr.db's profile tables through ProfileDao (MSGR-2.8-ANDROID): migration 0008 applies on SQLCipher, the profile key
 * is generated once at the first open and survives a reopen, and a contact's name, username or address-book name
 * retitles their direct conversation — which is what the chat list's initials are drawn from. MSGR-18.4-ANDROID: a
 * contact known by none of them is "Unknown", never their number or aci.
 */
@RunWith(AndroidJUnit4::class)
class ProfileDaoTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule())

    private fun db(): MsgrDb = runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) } }

    /** Runs [block] on the single-writer dispatcher; the database is opened first, outside it, so nothing nests. */
    private fun <T> onDb(block: (MsgrDb) -> T): T {
        val db = db()
        return runBlocking { withContext(MsgrDb.dispatcher) { block(db) } }
    }

    @Test
    fun theProfileKeyIsGeneratedAtFirstOpenAndStableAcrossAReopen() {
        val first = onDb { it.profiles.selfProfileKey() }

        closeMsgrDb()
        val again = onDb { it.profiles.selfProfileKey() }

        assertEquals("profile key after reopen", first, again)
        assertEquals("profile key size", ProfileKey.SIZE, first.bytes().size)
    }

    /** MSGR-18.4-ANDROID: before a name or username is known the title is "Unknown" — never the aci or the number. */
    @Test
    fun aContactsTitleFollowsNameThenUsernameAndIsUnknownBeforeEitherAndRetitlesTheConversation() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        assertEquals("title before anything is known", UNKNOWN, conversations.conversation(id).first()?.title)

        onDb { it.profiles.recordDiscovered(PEER, "+15555550100", null, 1L) }
        assertEquals("title with only a number", UNKNOWN, conversations.conversation(id).first()?.title)
        onDb { it.profiles.recordUsername(PEER, "ada.07") }
        assertEquals("title with a username", "ada.07", conversations.conversation(id).first()?.title)
        onDb { it.profiles.setContactProfile(PEER, "Ada Lovelace", null, null, 2L) }
        assertEquals("title with a name", "Ada Lovelace", conversations.conversation(id).first()?.title)
    }

    /** MSGR-2.11-ANDROID AC1: profile name, then username, then the address-book name — each step retitles the chat. */
    @Test
    fun aContactsTitleFollowsNameThenUsernameThenContactNameAndRetitlesTheConversation() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)

        onDb { it.profiles.recordDiscovered(PEER, "+15555550100", "Ada (book)", 1L) }
        assertEquals("title with a contact name", "Ada (book)", conversations.conversation(id).first()?.title)
        onDb { it.profiles.recordUsername(PEER, "ada.07") }
        assertEquals("title with a username", "ada.07", conversations.conversation(id).first()?.title)
        onDb { it.profiles.setContactProfile(PEER, "Ada Lovelace", null, null, 2L) }
        assertEquals("title with a name", "Ada Lovelace", conversations.conversation(id).first()?.title)
    }

    /**
     * MSGR-2.11-ANDROID AC2, the reported repro: a user added from device contacts with no profile and no username. The
     * discovery batch carries their address-book name, so the conversation opened with them afterwards — and the
     * conversation that existed before — reads that name, never the number or the account id. Pre-fix the batch could
     * carry only (aci, e164) and the title rule had no contact-name slot (docs/evidence/msgr-2-11-android.md).
     */
    @Test
    fun aContactAddedFromDeviceContactsIsTitledByTheirContactName() = runBlocking {
        val conversations = db().conversations
        val existing = conversations.createOrOpenDirect(OTHER)

        val titles =
            db().profiles.recordDiscoveredAsync(
                listOf(
                    DiscoveredRecord(PEER, "+15555550100", "Ada Lovelace"),
                    DiscoveredRecord(OTHER, "+15555550101", "Charles Babbage"),
                ),
            )
        val id = conversations.createOrOpenDirect(PEER)

        assertEquals("titles", mapOf(PEER to "Ada Lovelace", OTHER to "Charles Babbage"), titles)
        assertEquals("new conversation title", "Ada Lovelace", conversations.conversation(id).first()?.title)
        assertEquals("retitled conversation", "Charles Babbage", conversations.conversation(existing).first()?.title)
        val stored = onDb { it.profiles.contact(PEER) }
        assertEquals("stored contact name", "Ada Lovelace", stored?.contactName)
        assertEquals("stored number", "+15555550100", stored?.e164)
    }

    /**
     * MSGR-2.11-ANDROID: the backup scan (MessageDao.conversationsPage) titles a direct conversation by ContactTitle
     * WITHOUT the address-book name, so that name never enters an archive, while the chat list keeps showing it — and
     * a profile name or username, which are safe to archive, still go into the backup rather than the raw aci.
     */
    @Test
    fun theBackupScanTitlesADirectConversationWithoutTheContactName() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        fun scanned() = onDb { msgr -> msgr.messages.conversationsPage(0, PAGE).single { it.row.id == id }.row.title }

        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada (book)")))
        assertEquals("chat-list title", "Ada (book)", conversations.conversation(id).first()?.title)
        assertEquals("archived title with only a contact name", UNKNOWN, scanned())
        onDb { it.profiles.recordUsername(PEER, "ada.07") }
        assertEquals("archived title with a username", "ada.07", scanned())
        onDb { it.profiles.setContactProfile(PEER, "Ada Lovelace", null, null, 2L) }
        assertEquals("archived title with a name", "Ada Lovelace", scanned())
    }

    /** A later run without a name for the number (renamed or removed card) stops titling the contact by the old one. */
    @Test
    fun aLaterRunWithoutAContactNameClearsTheOldOne() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada Lovelace")))

        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", null)))
        closeMsgrDb()

        assertEquals("stored contact name", null, onDb { it.profiles.contact(PEER)?.contactName })
        assertEquals("title", UNKNOWN, db().conversations.conversation(id).first()?.title)
    }

    @Test
    fun aContactNameSurvivesAReopen() = runBlocking {
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "  Ada Lovelace ")))

        closeMsgrDb()

        assertEquals("stored contact name", "Ada Lovelace", onDb { it.profiles.contact(PEER)?.contactName })
        assertEquals("title", "Ada Lovelace", onDb { it.profiles.contact(PEER)?.title })
    }

    @Test
    fun aDiscoveryRunCommitsAsOneWriteAndReturnsEachMatchsTitle() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        onDb { it.profiles.recordUsername(OTHER, "ada.07") }
        val profilesBefore = db().profiles.writes.value
        val conversationsBefore = conversations.writes.value

        val titles =
            db().profiles.recordDiscoveredAsync(
                listOf(DiscoveredRecord(PEER, "+15555550100"), DiscoveredRecord(OTHER, "+15555550101", "Ada (book)")),
            )

        assertEquals("profile writes announced", profilesBefore + 1, db().profiles.writes.value)
        assertEquals("chat-list writes announced", conversationsBefore + 1, conversations.writes.value)
        assertEquals("titles", mapOf(PEER to UNKNOWN, OTHER to "ada.07"), titles)
        assertEquals("retitled conversation", UNKNOWN, conversations.conversation(id).first()?.title)
        assertEquals("stored number", "+15555550101", onDb { it.profiles.contact(OTHER)?.e164 })
    }

    /**
     * MSGR-11.65-ANDROID nit 2: contactsAsync (the Add members picker's read) selects the column its row reader reads —
     * contact_name, which [ProfileDao]'s cursor mapping takes at index 11. Pre-fix the query selected eleven columns, so
     * every contact came back with no contact name (docs/evidence/msgr-11-65-android.md). Rows without a number come
     * back too: the Recent chats tab names people through them.
     */
    @Test
    fun everyContactReadsBackWithItsContactNameAndNumber() = runBlocking {
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada Lovelace")))
        onDb { it.profiles.recordUsername(OTHER, "ada.07") }

        val contacts = db().profiles.contactsAsync().associateBy { it.aci }

        assertEquals("contacts read back", setOf(PEER, OTHER), contacts.keys)
        assertEquals("contact name", "Ada Lovelace", contacts[PEER]?.contactName)
        assertEquals("number", "+15555550100", contacts[PEER]?.e164)
        assertEquals("username of a contact with no number", "ada.07", contacts[OTHER]?.username)
        assertEquals("no number", null, contacts[OTHER]?.e164)
    }

    /**
     * MSGR-11.65-ANDROID nit 2: contactsAsync reads only the columns the Add members picker uses (aci, name, username,
     * e164, contact_name, nickname). A contact's profile key, about text, avatar and fetch time stay in msgr.db, while
     * [ProfileDao.contact] still reads them.
     */
    @Test
    fun contactsReadsOnlyThePickersColumns() = runBlocking {
        val avatar = StoredAvatar(PEER, "https://objects.test/avatars/$PEER/AAAAAAAAAAAAAAAAAAAAAA", 3L)
        onDb {
            it.profiles.setContactProfileKey(PEER, ProfileKey.generate())
            it.profiles.setContactProfile(PEER, "Ada Lovelace", "About Ada", avatar, 4L)
            it.profiles.recordUsername(PEER, "ada.07")
        }

        val read = db().profiles.contactsAsync().single { it.aci == PEER }
        val full = onDb { it.profiles.contact(PEER) }

        assertEquals("picker fields", listOf("Ada Lovelace", "ada.07"), listOf(read.name, read.username))
        val unread = listOf(read.profileKey, read.about, read.avatarFile, read.fetchedAt)
        assertEquals("unread columns left out", listOf(null, null, null, null), unread)
        assertNotNull("contact() still reads the profile key", full?.profileKey)
        assertEquals("contact() still reads about", "About Ada", full?.about)
    }

    @Test
    fun anEmptyDiscoveryRunWritesNothing() = runBlocking {
        val before = db().profiles.writes.value

        val titles = db().profiles.recordDiscoveredAsync(emptyList())

        assertEquals("titles", emptyMap<String, String>(), titles)
        assertEquals("writes announced", before, db().profiles.writes.value)
    }

    /**
     * MSGR-11.62-ANDROID (review nit on MSGR-2.11-ANDROID): a contact whose entry was deleted from the address book is
     * not matched by the next run at all, so no record could clear its name. A COMPLETE run clears it — in SQLCipher,
     * across a reopen — and retitles the chat by the next fallback, while a name the run still saw, a username-only
     * contact and the deleted contact's number are untouched. Pre-fix the name stayed and kept titling the chat.
     */
    @Test
    fun aCompleteRunClearsTheContactNameOfAnEntryDeletedFromTheAddressBook() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        onDb { it.profiles.recordUsername(SELF, "grace.01") }
        val bob = DiscoveredRecord(OTHER, "+15555550101", "Bob")
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada (book)"), bob), true)
        assertEquals("title before the deletion", "Ada (book)", conversations.conversation(id).first()?.title)

        val titles = db().profiles.recordDiscoveredAsync(listOf(bob), complete = true)
        closeMsgrDb()

        val peer = onDb { it.profiles.contact(PEER) }
        assertEquals("titles of the run's matches", mapOf(OTHER to "Bob"), titles)
        assertEquals("deleted entry's stored contact name", null, peer?.contactName)
        assertEquals("deleted entry's stored number", "+15555550100", peer?.e164)
        assertEquals("retitled conversation", UNKNOWN, db().conversations.conversation(id).first()?.title)
        assertEquals("a name still in the book", "Bob", onDb { it.profiles.contact(OTHER)?.contactName })
        assertEquals("a username-only contact", "grace.01", onDb { it.profiles.contact(SELF)?.title })
    }

    /** MSGR-11.62-ANDROID: a run cut short (or without the address book) did not see every entry and clears nothing. */
    @Test
    fun anIncompleteRunKeepsTheContactNameOfAnEntryItDidNotMatch() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada (book)")), true)

        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(OTHER, "+15555550101", "Bob")), complete = false)
        db().profiles.recordDiscoveredAsync(emptyList(), complete = false)

        assertEquals("stored contact name", "Ada (book)", onDb { it.profiles.contact(PEER)?.contactName })
        assertEquals("title", "Ada (book)", conversations.conversation(id).first()?.title)
    }

    /**
     * MSGR-11.62-ANDROID: a complete run over an emptied address book matches nothing yet must still clear every name
     * (pre-fix an empty run returned before writing anything), announcing once; with no name left, it writes nothing.
     */
    @Test
    fun aCompleteRunOverAnEmptiedAddressBookClearsEveryNameOnce() = runBlocking {
        val conversations = db().conversations
        val id = conversations.createOrOpenDirect(PEER)
        db().profiles.recordDiscoveredAsync(listOf(DiscoveredRecord(PEER, "+15555550100", "Ada (book)")), true)
        val profilesBefore = db().profiles.writes.value
        val conversationsBefore = conversations.writes.value

        val titles = db().profiles.recordDiscoveredAsync(emptyList(), complete = true)

        assertEquals("titles", emptyMap<String, String>(), titles)
        assertEquals("stored contact name", null, onDb { it.profiles.contact(PEER)?.contactName })
        assertEquals("retitled conversation", UNKNOWN, conversations.conversation(id).first()?.title)
        assertEquals("profile writes announced", profilesBefore + 1, db().profiles.writes.value)
        assertEquals("chat-list writes announced", conversationsBefore + 1, conversations.writes.value)

        db().profiles.recordDiscoveredAsync(emptyList(), complete = true)
        assertEquals("writes announced with no name left", profilesBefore + 1, db().profiles.writes.value)
    }

    @Test
    fun aNewConversationWithAKnownContactStartsWithTheirTitle() = runBlocking {
        db().profiles.recordUsernameAsync(PEER, "ada.07")

        val id = db().conversations.createOrOpenDirect(PEER)

        assertEquals("new conversation title", "ada.07", db().conversations.conversation(id).first()?.title)
    }

    @Test
    fun keysAndKeySharesRoundTrip() {
        val key = ProfileKey.generate()

        val changed = onDb { it.profiles.setContactProfileKey(PEER, key) }
        val unchanged = onDb { it.profiles.setContactProfileKey(PEER, key) }
        val needsBefore = onDb { it.profiles.needsKeyShare(PEER) }
        onDb { it.profiles.markKeyShared(PEER) }
        closeMsgrDb()

        assertTrue("first key store reported no change", changed)
        assertFalse("same key reported a change", unchanged)
        assertTrue("a new contact did not need the key", needsBefore)
        assertFalse("key share forgotten after reopen", onDb { it.profiles.needsKeyShare(PEER) })
        assertEquals("stored key", key, onDb { it.profiles.contact(PEER)?.profileKey })
    }

    @Test
    fun fetchedAtRoundTripsAndAvatarVersionsListOnlyContactsWithAnAvatar() = runBlocking {
        onDb {
            it.profiles.setContactProfile(PEER, "Ada", null, StoredAvatar(PEER), 5L)
            it.profiles.setContactProfile(OTHER, "Grace", null, null, 6L)
        }

        assertEquals("fetchedAt", 5L, onDb { it.profiles.contact(PEER)?.fetchedAt })
        assertEquals("never fetched", null, onDb { it.profiles.contact(SELF)?.fetchedAt })
        assertEquals("avatar versions (MSGR-2.14)", mapOf(PEER to 5L), db().profiles.avatarVersions.first())
    }

    /** MSGR-2.14 review: a known picture's version is when its file was replaced, so a later refetch keeps it. */
    @Test
    fun theAvatarIdentityRoundTripsAndItsReplacementTimeIsTheVersion() = runBlocking {
        val avatar = StoredAvatar(PEER, "https://objects.test/avatars/$PEER/AAAAAAAAAAAAAAAAAAAAAA", 3L)
        onDb { it.profiles.setContactProfile(PEER, "Ada", null, avatar, 9L) }

        assertEquals("stored avatar", avatar, onDb { it.profiles.contact(PEER)?.storedAvatar })
        assertEquals("fetchedAt", 9L, onDb { it.profiles.contact(PEER)?.fetchedAt })
        assertEquals("avatar versions", mapOf(PEER to 3L), db().profiles.avatarVersions.first())
    }

    @Test
    fun theSelfProfileIsStoredAndReEmitted() = runBlocking {
        val profile = SelfProfile("Ada", "Engines", "avatars/$SELF/AAAAAAAAAAAAAAAAAAAAAA", "x")

        onDb { it.profiles.setSelfProfile(profile) }

        assertEquals("self profile", profile, db().profiles.self.first())
        assertNotNull("profile key after a profile write", onDb { it.profiles.selfProfileKey() })
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val OTHER = "9d8c7b6a-5f4e-4d3c-8b2a-1f0e9d8c7b6a"
        const val SELF = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val PAGE = 10
        const val UNKNOWN = ContactTitle.UNKNOWN
    }
}
