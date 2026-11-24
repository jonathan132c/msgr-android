package app.msgr.android.ui.nav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-23.2-ANDROID: the bottom bar's tabs follow Privacy's Stories switch — the pure rule under ShellTabBar; and
 * MSGR-11.154-ANDROID: an unread switch yields no tab list, so cold start draws neither bar before msgr.db answers.
 */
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

    @Test
    fun `while the switch is not read yet there is no tab list, neither four tabs nor three`() {
        assertNull(visibleTabs(storiesOn = read(null)), "tabs unread")
    }

    @Test
    fun `a read switch gives the same tabs as the plain rule`() {
        assertEquals(visibleTabs(storiesOn = true), visibleTabs(storiesOn = read(true)), "tabs read on")
        assertEquals(visibleTabs(storiesOn = false), visibleTabs(storiesOn = read(false)), "tabs read off")
    }

    /** The switch as rememberStoriesOn reports it: nullable, so the call takes the unread-aware overload. */
    private fun read(value: Boolean?): Boolean? = value
}
