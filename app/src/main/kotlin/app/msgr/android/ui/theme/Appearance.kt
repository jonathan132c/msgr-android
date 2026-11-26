package app.msgr.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/**
 * The app's appearance choice (MSGR-25.3-ANDROID). Nothing stores a choice yet: the later Appearance setting will
 * persist one, and until then every install — fresh or upgraded from the dark-only build — has none, which means
 * [System].
 */
enum class Appearance { System, Light, Dark }

/**
 * The ONE owner of the System behavior: whether the app renders dark for a [saved] choice (null = none made) and the
 * device's [systemDark] setting. No choice and [Appearance.System] follow the device; Light and Dark override it.
 * Pure so it tests on the JVM; the Appearance setting's System option reuses it instead of re-deciding.
 */
fun resolveDarkTheme(
    saved: Appearance?,
    systemDark: Boolean,
): Boolean = when (saved) {
    null, Appearance.System -> systemDark
    Appearance.Light -> false
    Appearance.Dark -> true
}

/**
 * The resolved appearance in composition. [isSystemInDarkTheme] reads the configuration's uiMode, so a device toggle
 * recomposes here live (MainActivity handles uiMode changes itself instead of being recreated).
 */
@Composable
fun rememberResolvedDarkTheme(saved: Appearance? = null): Boolean = resolveDarkTheme(saved, isSystemInDarkTheme())

/** The palette for a resolved appearance. */
fun paletteFor(dark: Boolean): MsgrPalette = if (dark) DarkPalette else LightPalette
