package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.contact.ContactProfileRoute
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.safety.SafetyNumberRoute
import app.msgr.android.ui.safety.SafetyNumberTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.profile.ContactTitle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * MSGR-11.91-ANDROID: production routes over SQLCipher and ProfileDao's live contact flow, never corrected UI-state
 * fixtures. Nickname identity copy uses only a profile name or username; address-book names remain display titles.
 * The credentials rule supplies a local TLS relay, so no deployed service or second device is involved.
 */
@RunWith(AndroidJUnit4::class)
class NicknameIdentityRouteTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private fun seed(fixture: Names) {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 0))
        runBlocking {
            val db = MsgrDb.get(targetContext())
            db.withStore { it.saveIdentity(SignalProtocolAddress(MARA, 1), IdentityKeyPair.generate().publicKey) }
            withContext(MsgrDb.dispatcher) {
                db.profiles.recordDiscovered(MARA, TEST_NUMBER, fixture.book, 1L)
                fixture.name?.let { db.profiles.setContactProfile(MARA, it, null, null, 1L) }
                fixture.username?.let { db.profiles.recordUsername(MARA, it) }
                fixture.nickname?.let { check(db.nicknames.apply(MARA, it, 1L)) }
            }
        }
    }

    private fun writeIdentity(names: Names) = runBlocking {
        val db = MsgrDb.get(targetContext())
        withContext(MsgrDb.dispatcher) {
            db.profiles.setContactProfile(MARA, names.name.orEmpty(), null, null, 1L)
            db.profiles.recordUsername(MARA, names.username.orEmpty())
        }
    }

    private fun showContact(names: Names) {
        seed(names)
        compose.setContent {
            MsgrTheme {
                ContactProfileRoute(
                    conversationId = "mara",
                    onBack = {},
                    onOpenVerify = {},
                    onOpenTimer = {},
                    onStartCall = { _, _ -> },
                )
            }
        }
        val title = ContactTitle.of(names.name, names.username, names.book, names.nickname)
        compose.awaitNode(hasTestTag(ContactProfileTags.TITLE) and hasText(title))
        // A nickname row with its stored value proves the contact flow has loaded, even without an identity name.
        val row = names.nickname?.let { "Nickname: $it" } ?: "Add nickname"
        compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME) and hasText(row, substring = true))
    }

    private fun openSheet(names: Names) {
        showContact(names)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME).performClick()
        compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_FIELD))
    }

    private fun assertSubtitle(names: Names, expected: String?) {
        showContact(names)
        if (expected == null) {
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_SUBTITLE).assertDoesNotExist()
        } else {
            compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_SUBTITLE) and hasText(expected))
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_SUBTITLE).assertTextEquals(expected)
        }
    }

    private fun assertSheetTitle(names: Names, expected: String) {
        openSheet(names)
        compose.onNode(heading(expected)).assertTextEquals(expected)
    }

    private fun assertSheetBody(names: Names, firstName: String?) {
        openSheet(names)
        val ending = firstName?.let { "$it is never told." } ?: "They are never told."
        compose.onNode(hasText(BODY_PREFIX + ending)).assertTextEquals(BODY_PREFIX + ending)
    }

    private fun showSafety(names: Names) {
        seed(names)
        compose.setContent {
            MsgrTheme {
                SafetyNumberRoute(
                    conversationId = "mara",
                    onBack = {},
                    lifecycleOwner = ProcessLifecycleOwner.get(),
                    scanner = {},
                )
            }
        }
        compose.awaitNode(hasTestTag(SafetyNumberTags.DIGITS))
        compose.awaitNode(hasTestTag(SafetyNumberTags.INTRO) and hasText(INTRO))
    }

    private fun assertSafetyDisplayCopy() {
        compose.onNodeWithTag(SafetyNumberTags.INTRO).assertTextEquals(INTRO)
        compose.onNodeWithTag(SafetyNumberTags.VERIFIED_FOOTNOTE)
            .assertTextEquals("A check shows next to Mars in your chats.")
    }

    private fun assertSafetyNote(names: Names, identity: String) {
        showSafety(names)
        val note = "Mars is your nickname for $identity."
        compose.awaitNode(hasTestTag(SafetyNumberTags.NICKNAME_NOTE) and hasText(note))
        compose.onNodeWithTag(SafetyNumberTags.NICKNAME_NOTE).assertTextEquals(note)
        assertSafetyDisplayCopy()
    }

    private fun assertAbsentSafetyNote(names: Names) {
        showSafety(names)
        // Establish a visible note on THIS mounted route before testing asynchronous disappearance. This also
        // prevents a cold-start assertion from passing just because rememberContact has not emitted yet.
        writeIdentity(PROFILE)
        compose.awaitNode(hasTestTag(SafetyNumberTags.NICKNAME_NOTE) and hasText(PROFILE_NOTE))
        writeIdentity(USERNAME_ONLY)
        compose.awaitNode(hasTestTag(SafetyNumberTags.NICKNAME_NOTE) and hasText(USERNAME_NOTE))
        writeIdentity(names)
        // Wait for the previous identity's rendered note to change, then assert absence. Before the fix it was
        // replaced by an address-book/Unknown note: that must fail an assertion, not a disappearance timeout.
        compose.awaitNoNode(hasTestTag(SafetyNumberTags.NICKNAME_NOTE) and hasText(USERNAME_NOTE))
        compose.onNodeWithTag(SafetyNumberTags.NICKNAME_NOTE).assertDoesNotExist()
        assertSafetyDisplayCopy()
    }

    @Test
    fun subtitleUsesTheTrimmedProfileNameBeforeUsernameAndAddressBookName() {
        assertSubtitle(PROFILE, "Nickname · profile name Mara Okafor")
    }

    @Test
    fun subtitleUsesTheTrimmedUsernameWhenTheProfileNameIsBlank() {
        assertSubtitle(USERNAME_ONLY, "Nickname · profile name mara.42")
    }

    @Test
    fun subtitleIsAbsentForAnAddressBookNameOnly() {
        assertSubtitle(BOOK_ONLY, null)
    }

    @Test
    fun subtitleIsAbsentWhenNoIdentityIsKnown() {
        assertSubtitle(ABSENT, null)
    }

    @Test
    fun subtitleIsAbsentWhenAllIdentityInputsAreBlank() {
        assertSubtitle(BLANK, null)
    }

    @Test
    fun subtitleFollowsIdentityChangesWithoutRemountingTheContactRoute() {
        showContact(PROFILE)
        val subtitle = hasTestTag(ContactProfileTags.NICKNAME_SUBTITLE)
        compose.awaitNode(subtitle and hasText("Nickname · profile name Mara Okafor"))
        writeIdentity(USERNAME_ONLY)
        compose.awaitNode(subtitle and hasText("Nickname · profile name mara.42"))
        writeIdentity(BOOK_ONLY)
        compose.awaitNoNode(subtitle and hasText("Nickname · profile name mara.42"))
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SUBTITLE).assertDoesNotExist()
        compose.onNodeWithTag(ContactProfileTags.TITLE).assertTextEquals("Mars")
    }

    @Test
    fun sheetTitleUsesTheProfileName() {
        assertSheetTitle(PROFILE, "Nickname for Mara Okafor")
    }

    @Test
    fun sheetTitleUsesTheUsernameWhenTheProfileNameIsBlank() {
        assertSheetTitle(USERNAME_ONLY, "Nickname for mara.42")
    }

    @Test
    fun sheetTitleIsGenericForAnAddressBookNameOnly() {
        assertSheetTitle(BOOK_ONLY, "Nickname")
    }

    @Test
    fun sheetTitleIsGenericWhenNoIdentityIsKnown() {
        assertSheetTitle(ABSENT, "Nickname")
    }

    @Test
    fun sheetTitleIsGenericWhenIdentityInputsAreBlank() {
        assertSheetTitle(BLANK, "Nickname")
    }

    @Test
    fun sheetTitleDoesNotFallBackToTheAddressBookDisplayTitleWithoutANickname() {
        assertSheetTitle(BOOK_ONLY.copy(nickname = null), "Nickname")
    }

    @Test
    fun sheetTitleDoesNotFallBackToTheUnknownDisplayTitleWithoutANickname() {
        assertSheetTitle(ABSENT.copy(nickname = null), "Nickname")
    }

    @Test
    fun sheetBodyUsesTheProfileFirstName() {
        assertSheetBody(PROFILE, "Mara")
    }

    @Test
    fun sheetBodyUsesTheUsernameWhenTheProfileNameIsBlank() {
        assertSheetBody(USERNAME_ONLY, "mara.42")
    }

    @Test
    fun sheetBodyIsGenericForAnAddressBookNameOnly() {
        assertSheetBody(BOOK_ONLY, null)
    }

    @Test
    fun sheetBodyIsGenericWhenNoIdentityIsKnown() {
        assertSheetBody(ABSENT, null)
    }

    @Test
    fun sheetBodyIsGenericWhenIdentityInputsAreBlank() {
        assertSheetBody(BLANK, null)
    }

    @Test
    fun sheetBodyDoesNotFallBackToTheAddressBookDisplayTitleWithoutANickname() {
        assertSheetBody(BOOK_ONLY.copy(nickname = null), null)
    }

    @Test
    fun sheetBodyDoesNotFallBackToTheUnknownDisplayTitleWithoutANickname() {
        assertSheetBody(ABSENT.copy(nickname = null), null)
    }

    @Test
    fun sheetTitleAndBodyFollowIdentityChangesWhileTheSheetStaysOpen() {
        openSheet(PROFILE)
        compose.onNode(heading("Nickname for Mara Okafor")).assertExists()
        compose.onNode(hasText(BODY_PREFIX + "Mara is never told.")).assertExists()

        writeIdentity(USERNAME_ONLY)
        compose.awaitNode(heading("Nickname for mara.42"))
        compose.awaitNode(hasText(BODY_PREFIX + "mara.42 is never told."))

        writeIdentity(BOOK_ONLY)
        compose.awaitNode(heading("Nickname"))
        compose.awaitNode(hasText(BODY_PREFIX + "They are never told."))
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).assertTextEquals("Mars")
    }

    @Test
    fun emptyFieldStillPreviewsTheAddressBookDisplayTitleAndTypedTextPreviewsTheTrimmedNickname() {
        openSheet(BOOK_ONLY)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        val preview = hasTestTag(ContactProfileTags.NICKNAME_PREVIEW)
        compose.onNode(preview and hasText("Mara from contacts")).assertExists()

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput("  New name  ")
        compose.onNode(preview and hasText("New name")).assertExists()
        compose.onNode(heading("Nickname")).assertExists()
        compose.onNode(hasText(BODY_PREFIX + "They are never told.")).assertExists()
    }

    @Test
    fun emptyFieldStillPreviewsUnknownWhenNeitherIdentityNorAddressBookNameIsKnown() {
        openSheet(ABSENT)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        compose.onNode(hasTestTag(ContactProfileTags.NICKNAME_PREVIEW) and hasText("Unknown")).assertExists()
        compose.onNode(heading("Nickname")).assertExists()
    }

    @Test
    fun safetyNoteUsesTheProfileNameAndOtherCopyKeepsTheNickname() {
        assertSafetyNote(PROFILE, "Mara Okafor")
    }

    @Test
    fun safetyNoteUsesTheUsernameWhenTheProfileNameIsBlank() {
        assertSafetyNote(USERNAME_ONLY, "mara.42")
    }

    @Test
    fun safetyNoteIsAbsentForAnAddressBookNameOnlyAndDisappearsWhenIdentityIsRemoved() {
        assertAbsentSafetyNote(BOOK_ONLY)
    }

    @Test
    fun safetyNoteIsAbsentWithoutAnIdentityAndDisappearsWhenIdentityIsRemoved() {
        assertAbsentSafetyNote(ABSENT)
    }

    @Test
    fun safetyNoteIsAbsentForBlankIdentityInputsAndDisappearsWhenIdentityIsRemoved() {
        assertAbsentSafetyNote(BLANK)
    }

    private data class Names(
        val name: String? = null,
        val username: String? = null,
        val book: String? = null,
        val nickname: String? = "Mars",
    )

    private companion object {
        const val MARA = ConversationFixture.MARA_ACI
        const val BODY_PREFIX =
            "Only you see this. It replaces their profile name and username everywhere in the app, " +
                "on all your linked devices. "
        const val INTRO = "Compare this with Mars's screen, or scan their code, to confirm nobody is between you."
        const val PROFILE_NOTE = "Mars is your nickname for Mara Okafor."
        const val USERNAME_NOTE = "Mars is your nickname for mara.42."
        val PROFILE = Names(name = "  Mara Okafor  ", username = "mara.42", book = "Mara from contacts")
        val USERNAME_ONLY = Names(name = " \t ", username = "  mara.42  ", book = "Mara from contacts")
        val BOOK_ONLY = Names(book = "Mara from contacts")
        val ABSENT = Names()
        val BLANK = Names(name = " \t ", username = " \n ", book = " \t ")
    }
}
