package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavShellTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    // The shell only opens for a registered device (MSGR-3.2), so store a credential before the activity launches.
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(compose)

    private val tabs = listOf("Chats", "Calls", "Stories", "Settings")

    // "Chats" is both a tab label and the Chats screen title, so tab and title are told apart by role.
    private fun tab(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    private fun title(label: String): SemanticsMatcher = hasText(label) and isHeading()

    // MSGR-11.154-ANDROID: the bar draws no tab until msgr.db's Stories switch is read (off the main thread), so each
    // test first waits, bounded, for the settled four-tab bar.
    @Before
    fun awaitTabs() = tabs.forEach { compose.awaitNode(tab(it)) }

    @Test
    fun allFourTabsExistAndChatsIsTheStartScreen() {
        tabs.forEach { compose.onNode(tab(it)).assertIsDisplayed() }
        compose.onNode(title("Chats")).assertIsDisplayed()
        compose.onNode(tab("Chats")).assertIsSelected()
    }

    @Test
    fun clickingEachTabShowsItsTitle() {
        // Reverse order so every click is a real navigation (Chats is already the start destination last).
        tabs.reversed().forEach { label ->
            compose.onNode(tab(label)).performClick()
            // onNode waits for the composition to go idle after the click — no sleeps.
            compose.onNode(title(label)).assertIsDisplayed()
            compose.onNode(tab(label)).assertIsSelected()
        }
    }

    @Test
    fun everyTabMeetsTheFortyFourDpTouchTarget() {
        tabs.forEach { label ->
            compose
                .onNode(tab(label))
                .assertHeightIsAtLeast(44.dp)
                .assertWidthIsAtLeast(44.dp)
        }
    }
}
