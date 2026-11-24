package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.nav.MsgrTabBar
import app.msgr.android.ui.nav.ShellTags
import app.msgr.android.ui.nav.TopLevelTab
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.154-ANDROID AC2's "no layout jump", measured on the stateless [MsgrTabBar]: while the Stories switch is not
 * read (null tabs) the bar draws no tab item yet keeps the settled bar's measured bounds, so when the stored value
 * arrives the four (or three) tabs only APPEAR — the bar, and the Scaffold content padded above it, never move.
 */
@RunWith(AndroidJUnit4::class)
class StoriesTabBarUnknownTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theUnreadBarHasNoTabsAndTheSameBoundsAsTheSettledFourAndThreeTabBars() {
        var tabs by mutableStateOf<List<TopLevelTab>?>(null)
        compose.setContent { MsgrTheme { MsgrTabBar(currentDestination = null, onSelect = {}, tabs = tabs) } }

        val unread = compose.onNodeWithTag(ShellTags.TAB_BAR).getBoundsInRoot()
        assertEquals("tab items while unread", 0, tabCount())
        assertTrue("the unread bar collapsed: $unread", unread.bottom - unread.top > MIN_BAR_HEIGHT)

        compose.runOnIdle { tabs = TopLevelTab.entries }
        val four = compose.onNodeWithTag(ShellTags.TAB_BAR).getBoundsInRoot()
        assertEquals("tab items once on", 4, tabCount())
        assertEquals("bar bounds unread vs four tabs", unread, four)

        compose.runOnIdle { tabs = TopLevelTab.entries - TopLevelTab.Stories }
        val three = compose.onNodeWithTag(ShellTags.TAB_BAR).getBoundsInRoot()
        assertEquals("tab items once off", 3, tabCount())
        assertEquals("bar bounds unread vs three tabs", unread, three)
    }

    private fun tabCount(): Int = compose.onAllNodes(isTab).fetchSemanticsNodes().size

    private companion object {
        /** NavigationBar's container is 80dp; anything near it proves the chrome kept its height with no items. */
        val MIN_BAR_HEIGHT = 72.dp

        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    }
}
