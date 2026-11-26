package app.msgr.android.ui.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-25.3-ANDROID: [resolveDarkTheme] is the one owner of the System behavior. */
class AppearanceResolutionTest {
    @Test
    fun `with no choice saved the device setting decides, both ways`() {
        // A fresh install and an install upgraded from the dark-only build both have no stored choice: the same input.
        assertEquals(false, resolveDarkTheme(saved = null, systemDark = false), "no choice, system light")
        assertEquals(true, resolveDarkTheme(saved = null, systemDark = true), "no choice, system dark")
    }

    @Test
    fun `System follows the device exactly as no choice does`() {
        listOf(false, true).forEach { systemDark ->
            assertEquals(
                resolveDarkTheme(saved = null, systemDark = systemDark),
                resolveDarkTheme(saved = Appearance.System, systemDark = systemDark),
                "System with the device dark=$systemDark",
            )
        }
    }

    @Test
    fun `Light and Dark override the device setting`() {
        listOf(false, true).forEach { systemDark ->
            assertEquals(false, resolveDarkTheme(Appearance.Light, systemDark), "Light, device dark=$systemDark")
            assertEquals(true, resolveDarkTheme(Appearance.Dark, systemDark), "Dark, device dark=$systemDark")
        }
    }
}
