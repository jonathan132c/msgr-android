package app.msgr.android

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.safety.SafetyNumberActions
import app.msgr.android.ui.safety.SafetyNumberScreen
import app.msgr.android.ui.safety.SafetyNumberTags
import app.msgr.android.ui.safety.SafetyNumberUiState
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-18.4-ANDROID: Verify safety number's copy uses the displayed name — the compare line and the Mark as verified
 * footnote name it, and "<nickname> is your nickname for <profile name>." shows only while a nickname is set.
 */
@RunWith(AndroidJUnit4::class)
class SafetyNumberNicknameCopyTest {
    @get:Rule
    val compose = createComposeRule()

    private val actions =
        object : SafetyNumberActions {
            override fun onBack() = Unit

            override fun onScan() = Unit

            override fun onCancelScan() = Unit

            override fun onVerifiedChange(verified: Boolean) = Unit
        }

    private fun show(state: SafetyNumberUiState) {
        compose.setContent { MsgrTheme { SafetyNumberScreen(state, actions, scanner = {}) } }
    }

    @Test
    fun withANicknameTheCopyNamesItAndSaysWhoseItIs() {
        show(SafetyNumberUiState(title = "Mars", nickname = "Mars", nicknamedName = "Mara Okafor"))

        compose
            .onNodeWithTag(SafetyNumberTags.INTRO)
            .assertTextEquals("Compare this with Mars's screen, or scan their code, to confirm nobody is between you.")
        compose.onNodeWithTag(SafetyNumberTags.NICKNAME_NOTE).assertTextEquals("Mars is your nickname for Mara Okafor.")
        compose
            .onNodeWithTag(SafetyNumberTags.VERIFIED_FOOTNOTE)
            .assertTextEquals("A check shows next to Mars in your chats.")
    }

    @Test
    fun withoutANicknameTheNoteIsAbsentAndTheCopyNamesTheProfileName() {
        show(SafetyNumberUiState(title = "Mara Okafor"))

        compose.onNodeWithTag(SafetyNumberTags.NICKNAME_NOTE).assertDoesNotExist()
        compose
            .onNodeWithTag(SafetyNumberTags.VERIFIED_FOOTNOTE)
            .assertTextEquals("A check shows next to Mara Okafor in your chats.")
    }
}
