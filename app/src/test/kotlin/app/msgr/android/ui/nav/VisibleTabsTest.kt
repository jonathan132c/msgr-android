package app.msgr.android.ui.nav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-23.2-ANDROID: the bottom bar's tabs follow Privacy's Stories switch — the pure rule under ShellTabBar. */
class VisibleTabsTest {
    @Test
    fun `with Stories on the bar holds all four tabs in the artboard's order`() {
        val labels = visibleTabs(storiesOn = true).map { it.label }

        assertEquals(listOf("Chats", "Calls", "Stories", "Settings"), labels, "tabs on")
    }

    @Test
    fun `with Stories off the bar holds exactly Chats, Calls and Settings`() {
        val labels = visibleTabs(storiesOn = false).map { it.label }

        assertEquals(listOf("Chats", "Calls", "Settings"), labels, "tabs off")
    }
}
