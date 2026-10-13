package app.msgr.android

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.username.UsernameActions
import app.msgr.android.ui.username.UsernameScreen
import app.msgr.android.ui.username.UsernameTags
import app.msgr.android.ui.username.UsernameUiState
import app.msgr.core.settings.FindByNumber
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The pure Username screen (MSGR-3.9-ANDROID): every node the artboard names, the warning only with find_by_number
 * Nobody, the disabled Reset, 44dp+ targets and inline validation. No DB, no network.
 */
@RunWith(AndroidJUnit4::class)
class UsernameScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = CopyOnWriteArrayList<String>()

    private val actions =
        object : UsernameActions {
            override fun onBack() {
                calls += "back"
            }

            override fun onInput(value: String) {
                calls += "input:$value"
            }

            override fun onSave() {
                calls += "save"
            }

            override fun onConfirm() {
                calls += "confirm"
            }

            override fun onShare() {
                calls += "share"
            }

            override fun onCopy() {
                calls += "copy"
            }

            override fun onDelete() {
                calls += "delete"
            }
        }

    private val intro =
        "Share this instead of your phone number. It is only used to start a chat and never shows as your name in " +
            "chat lists."
    private val helper = "The two digits are assigned for you so names can't be squatted or guessed."
    private val warning =
        "If you delete your username while \"Find me by number\" is set to Nobody, new people will have no way to " +
            "reach you."

    private fun confirmed(findByNumber: FindByNumber) = UsernameUiState(
        username = "rowan.42",
        input = "rowan",
        findByNumber = findByNumber,
        link = "https://msgr.invalid/u/rowan.42",
    )

    private fun show(state: UsernameUiState) {
        compose.setContent { MsgrTheme { UsernameScreen(state = state, actions = actions) } }
    }

    @Test
    fun withFindByNumberNobodyEveryArtboardNodeAndTheWarningExist() {
        show(confirmed(FindByNumber.Nobody))

        compose.onNode(heading("Username")).assertExists()
        compose.onNode(hasContentDescription("Back to privacy")).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText(intro)).assertExists()
        // Drawn uppercase, read in sentence case: no node carries the capitals.
        compose.onNode(hasText("Your username")).assertExists()
        compose.onAllNodes(hasText("YOUR USERNAME")).assertCountEquals(0)
        compose.onNode(hasTestTag(UsernameTags.CHIP) and hasText(".42")).assertExists()
        compose.onNode(hasText(helper)).assertExists()
        compose.onNode(hasContentDescription("QR code")).performScrollTo().assertExists()
        compose.onNode(hasTestTag(UsernameTags.URL) and hasText("https://msgr.invalid/u/rowan.42")).performScrollTo()
        compose.onNode(hasText("Share link")).performScrollTo()
        compose.onNode(hasTestTag(UsernameTags.SHARE)).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Copy")).performScrollTo()
        compose.onNode(hasTestTag(UsernameTags.COPY)).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText(warning)).performScrollTo().assertExists()
        compose
            .onNode(hasTestTag(UsernameTags.RESET) and hasText("Reset link and QR code"))
            .performScrollTo()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Available with username links")).performScrollTo().assertExists()
        compose
            .onNode(hasTestTag(UsernameTags.DELETE) and hasText("Delete username"))
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun withFindByNumberEveryoneTheWarningIsAbsent() {
        show(confirmed(FindByNumber.Everyone))

        compose.onNode(hasText("Delete username")).performScrollTo().assertExists()
        compose.onAllNodes(hasText(warning)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(UsernameTags.WARNING)).assertCountEquals(0)
    }

    @Test
    fun anInvalidNicknameShowsTheInlineErrorAndCannotBeSaved() {
        show(UsernameUiState(username = null, input = "ro", findByNumber = FindByNumber.Everyone, link = null))

        compose.onNode(hasText("3–32 letters, digits or underscores, starting with a letter")).assertExists()
        compose.onNode(hasTestTag(UsernameTags.SAVE)).assertIsNotEnabled()
        compose.onNode(hasTestTag(UsernameTags.CHIP) and hasText(".--")).assertExists()
        // No confirmed username: no QR card, warning or delete.
        compose.onAllNodes(hasContentDescription("QR code")).assertCountEquals(0)
        compose.onAllNodes(hasText("Delete username")).assertCountEquals(0)
    }

    @Test
    fun aPendingReservationShowsTheAssignedUsernameItsCountdownAndConfirm() {
        show(
            UsernameUiState(
                username = null,
                input = "rowan",
                findByNumber = FindByNumber.Everyone,
                link = null,
                reserved = "rowan.42",
                countdown = "4:59",
            ),
        )

        compose.onAllNodes(hasTestTag(UsernameTags.ERROR)).assertCountEquals(0)
        compose.onNode(hasTestTag(UsernameTags.CHIP) and hasText(".42")).assertExists()
        compose.onNode(hasTestTag(UsernameTags.RESERVED) and hasText("rowan.42", substring = true)).assertExists()
        compose.onNode(hasTestTag(UsernameTags.COUNTDOWN) and hasText("4:59", substring = true)).assertExists()
        compose.onNode(hasTestTag(UsernameTags.SAVE)).assertIsEnabled().assertHeightIsAtLeast(44.dp)
        compose.onNode(hasTestTag(UsernameTags.CONFIRM)).assertHeightIsAtLeast(44.dp).performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("confirm"), calls.toList())
    }

    @Test
    fun theButtonsReportTheirActions() {
        show(confirmed(FindByNumber.Nobody))

        compose.onNode(hasTestTag(UsernameTags.SHARE)).performScrollTo().performClick()
        compose.onNode(hasTestTag(UsernameTags.COPY)).performScrollTo().performClick()
        compose.onNode(hasTestTag(UsernameTags.DELETE)).performScrollTo().performClick()
        compose.onNode(hasTestTag(UsernameTags.RESET)).performScrollTo().performClick()
        compose.onNode(hasContentDescription("Back to privacy")).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals("actions reported: $calls", listOf("share", "copy", "delete", "back"), calls.toList())
    }
}
