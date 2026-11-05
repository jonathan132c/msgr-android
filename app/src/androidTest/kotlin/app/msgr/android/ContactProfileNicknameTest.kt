package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress

/**
 * MSGR-18.4-ANDROID AC2 on a device, through the production wiring: MainActivity over the app's real msgr.db and
 * messaging runtime. Mara's decrypted profile name is "Mara Okafor"; saving the nickname "Mars" from the contact
 * profile's Nickname row retitles the profile, the conversation header and the chat-list row to "Mars", with
 * "Nickname · profile name Mara Okafor" under the profile title; Remove nickname puts "Mara Okafor" back on all three.
 * Every step waits on its own node or on the stored value, never on a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ContactProfileNicknameTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    /** Mara's conversation, her key on record, and her decrypted profile name — which titles the chat. */
    private fun seed() {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 0))
        runBlocking {
            val db = MsgrDb.get(targetContext())
            db.withStore {
                it.saveIdentity(SignalProtocolAddress(MARA, 1), IdentityKeyPair.generate().publicKey)
            }
            withContext(MsgrDb.dispatcher) { db.profiles.setContactProfile(MARA, PROFILE_NAME, null, null, 1L) }
        }
    }

    private fun storedNickname(): String? = runBlocking {
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) }
        db.nicknames.nicknameAsync(MARA)?.shown
    }

    private fun tagged(
        tag: String,
        text: String,
    ): SemanticsMatcher = hasTestTag(tag) and hasText(text, substring = true)

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** From the chat list into Mara's conversation, then the header's avatar and name block. */
    private fun openProfile() {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
        compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
    }

    /** The three surfaces AC2 names, each showing [name]: profile title, conversation header, chat-list row. */
    private fun assertTitledEverywhere(
        scenario: ActivityScenario<MainActivity>,
        name: String,
    ) {
        compose.awaitNode(hasTestTag(ContactProfileTags.TITLE) and hasText(name))
        back(scenario)
        compose.awaitNode(tagged(ConversationTags.OPEN_PROFILE, name))
        back(scenario)
        compose.awaitNode(chatRow("mara") and hasText(name, substring = true))
    }

    @Test
    fun savingMarsRetitlesTheProfileTheHeaderAndTheChatRowAndRemovingItRestoresMaraOkafor() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(chatRow("mara") and hasText(PROFILE_NAME, substring = true))
            openProfile()
            compose.awaitNode(tagged(ContactProfileTags.NICKNAME, "Add nickname"))
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_SUBTITLE).assertDoesNotExist()
            compose.onNodeWithTag(ContactProfileTags.NICKNAME).assertHeightIsAtLeast(48.dp).performClick()

            compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_FIELD))
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput(NICKNAME)
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertHeightIsAtLeast(48.dp).performClick()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedNickname() == NICKNAME }
            compose.awaitNode(hasTestTag(ContactProfileTags.TITLE) and hasText(NICKNAME))
            compose.awaitNode(tagged(ContactProfileTags.NICKNAME_SUBTITLE, "Nickname · profile name $PROFILE_NAME"))
            compose.awaitNode(tagged(ContactProfileTags.NICKNAME, "Nickname: $NICKNAME"))
            assertTitledEverywhere(scenario, NICKNAME)

            openProfile()
            compose.onNodeWithTag(ContactProfileTags.NICKNAME).performClick()
            compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_REMOVE))
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_REMOVE).performClick()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedNickname() == null }
            compose.awaitNode(tagged(ContactProfileTags.NICKNAME, "Add nickname"))
            compose.onNodeWithTag(ContactProfileTags.NICKNAME_SUBTITLE).assertDoesNotExist()
            assertTitledEverywhere(scenario, PROFILE_NAME)
            assertEquals("stored title", PROFILE_NAME, storedConversations().single { it.id == "mara" }.title)
        }
    }

    private companion object {
        const val MARA = ConversationFixture.MARA_ACI
        const val PROFILE_NAME = "Mara Okafor"
        const val NICKNAME = "Mars"
    }
}
