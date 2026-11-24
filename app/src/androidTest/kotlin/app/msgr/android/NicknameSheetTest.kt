package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.contact.ContactProfileActions
import app.msgr.android.ui.contact.ContactProfileScreen
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.ContactProfileUiState
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-18.4-ANDROID AC3 on the stateless contact profile: the nickname sheet's field never holds more than 32
 * user-perceived characters — 33 typed leave the first 32 and the counter at "32/32" — and Save nickname is disabled
 * while the field holds only spaces; plus the sheet's own rules (title, Remove only while set, 48dp controls).
 */
@RunWith(AndroidJUnit4::class)
class NicknameSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()

    private val actions =
        object : ContactProfileActions {
            override fun onSaveNickname(text: String) {
                events += "save:$text"
            }

            override fun onRemoveNickname() {
                events += "remove"
            }
        }

    private fun openSheet(
        nickname: String? = null,
        nicknamedName: String? = "Mara Okafor",
        previewTitle: String = "Mara Okafor",
    ) {
        val state =
            ContactProfileUiState(
                title = nickname ?: previewTitle,
                profileName = nicknamedName,
                nickname = nickname,
                nicknamedName = nicknamedName,
                nicknamePreviewTitle = previewTitle,
            )
        compose.setContent { MsgrTheme { ContactProfileScreen(state, actions) } }
        compose.onNodeWithTag(ContactProfileTags.NICKNAME).assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_FIELD))
    }

    private fun fieldText(): String? = compose
        .onNodeWithTag(ContactProfileTags.NICKNAME_FIELD)
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.EditableText)
        ?.text

    @Test
    fun typing33CharactersLeaves32InTheFieldAndTheCounterAt32Of32() {
        openSheet()
        val typed = "abcdefghijklmnopqrstuvwxyz0123456"

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput(typed)

        assertEquals("typed length", 33, typed.length)
        compose.waitForIdle()
        assertEquals("field text", typed.take(32), fieldText())
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_COUNTER).assertTextEquals("32/32")
    }

    @Test
    fun aFieldOfOnlySpacesDisablesSaveNickname() {
        openSheet()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled()

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput("    ")

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_COUNTER).assertTextEquals("4/32")
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled().performClick()
        assertEquals("events after tapping a disabled Save", emptyList<String>(), events.toList())
    }

    @Test
    fun aNicknameEnablesSaveWhichReportsTheTextAndRemoveShowsOnlyWhileOneIsSet() {
        openSheet()
        compose.onNode(hasText("Nickname for Mara Okafor")).assertExists()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_REMOVE).assertDoesNotExist()

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput("Mars")

        compose.onNode(hasTestTag(ContactProfileTags.NICKNAME_PREVIEW) and hasText("Mars", substring = true))
            .assertExists()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsEnabled().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_CANCEL).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).performClick()
        compose.waitForIdle()
        assertEquals("events", listOf("save:Mars"), events.toList())
    }

    @Test
    fun aSetNicknameIsPrefilledUnchangedSaveIsDisabledAndRemoveReportsTheRemoval() {
        openSheet(nickname = "Mars")
        assertEquals("prefilled", "Mars", fieldText())
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled()

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_REMOVE).assertHeightIsAtLeast(48.dp).performClick()

        compose.waitForIdle()
        assertEquals("events", listOf("remove"), events.toList())
    }

    @Test
    fun absentIdentityUsesGenericTitleAndBodyWhileTheEmptyFieldPreviewsTheAddressBookTitle() {
        openSheet(nicknamedName = null, previewTitle = BOOK_TITLE)

        compose.onNode(heading("Nickname")).assertTextEquals("Nickname")
        compose.onNode(hasText(GENERIC_BODY)).assertTextEquals(GENERIC_BODY)
        compose.onNode(hasText("Nickname for $BOOK_TITLE")).assertDoesNotExist()
        assertPreview(BOOK_TITLE)

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput("  Mars  ")
        assertPreview("Mars")
        compose.onNode(heading("Nickname")).assertTextEquals("Nickname")
        compose.onNode(hasText(GENERIC_BODY)).assertTextEquals(GENERIC_BODY)

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        assertPreview(BOOK_TITLE)
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun blankIdentityUsesGenericCopyAndTheUnknownPreviewWithoutNamingTheNickname() {
        openSheet(nickname = "Mars", nicknamedName = " \t ", previewTitle = "Unknown")

        compose.onNode(heading("Nickname")).assertTextEquals("Nickname")
        compose.onNode(hasText(GENERIC_BODY)).assertTextEquals(GENERIC_BODY)
        compose.onNode(hasText("Nickname for Mars")).assertDoesNotExist()
        assertPreview("Mars")

        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        assertPreview("Unknown")
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_REMOVE).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun knownIdentityKeepsPersonalizedCopyAndTheProfileNameAsItsEmptyFieldPreview() {
        openSheet(nickname = "Mars")

        compose.onNode(heading("Nickname for Mara Okafor")).assertTextEquals("Nickname for Mara Okafor")
        compose.onNode(hasText(PERSONALIZED_BODY)).assertTextEquals(PERSONALIZED_BODY)
        assertPreview("Mars")
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        assertPreview("Mara Okafor")
    }

    @Test
    fun cancelDismissesAnEditedSheetWithoutSavingOrRemovingAndReopeningKeepsTheStoredValue() {
        openSheet(nickname = "Mars")
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextClearance()
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_FIELD).performTextInput("Other")
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_CANCEL).assertHeightIsAtLeast(48.dp).performClick()

        compose.awaitNoNode(hasTestTag(ContactProfileTags.NICKNAME_SHEET))
        assertEquals("events after Cancel", emptyList<String>(), events.toList())
        compose.onNodeWithTag(ContactProfileTags.NICKNAME).performClick()
        compose.awaitNode(hasTestTag(ContactProfileTags.NICKNAME_FIELD))
        assertEquals("stored value on reopen", "Mars", fieldText())
        compose.onNodeWithTag(ContactProfileTags.NICKNAME_SAVE).assertIsNotEnabled()
    }

    private fun assertPreview(title: String) {
        compose.onNode(hasTestTag(ContactProfileTags.NICKNAME_PREVIEW) and hasText(title)).assertExists()
    }

    private companion object {
        const val BOOK_TITLE = "Mara from contacts"
        const val BODY_PREFIX =
            "Only you see this. It replaces their profile name and username everywhere in the app, " +
                "on all your linked devices. "
        const val GENERIC_BODY = BODY_PREFIX + "They are never told."
        const val PERSONALIZED_BODY = BODY_PREFIX + "Mara is never told."
    }
}
