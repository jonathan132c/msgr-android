package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraQrSheet
import app.msgr.android.ui.camera.CameraQrSheetView
import app.msgr.android.ui.camera.CameraStatusBarIcons
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-31.13-ANDROID review round 1: a QR sheet draws the theme background behind the status bar, under the camera's
 * forced light icons ([CameraStatusBarIcons], composed for the whole camera route as CameraRoute does). The window's
 * MEASURED `isAppearanceLightStatusBars` (true = dark icons) is read once each composition settles: dark icons over a
 * sheet in the light theme (no white icons on the near-white bar), light ones in the dark theme, and the camera's
 * light icons back as soon as the sheet closes over the still-open camera.
 */
@RunWith(AndroidJUnit4::class)
class CameraQrSheetStatusBarTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val sheet = CameraQrSheet.Group("status-bar-link", "Tenants Union")

    @Test
    fun lightThemeSheetShowsDarkStatusBarIconsAndTheCameraLightOnesComeBackWhenItCloses() {
        setDarkIcons(true)
        var open by mutableStateOf(false)
        compose.setContent {
            MsgrTheme(dark = false) {
                CameraStatusBarIcons()
                if (open) CameraQrSheetView(sheet, onBack = {}, onJoined = {})
            }
        }
        assertDarkIcons(false, "light theme, camera viewfinder")
        compose.runOnIdle { open = true }
        assertDarkIcons(true, "light theme, QR sheet over the camera")
        compose.runOnIdle { open = false }
        assertDarkIcons(false, "light theme, sheet closed back to the camera")
    }

    @Test
    fun darkThemeSheetKeepsLightStatusBarIcons() {
        setDarkIcons(false)
        var open by mutableStateOf(false)
        compose.setContent {
            MsgrTheme(dark = true) {
                CameraStatusBarIcons()
                if (open) CameraQrSheetView(sheet, onBack = {}, onJoined = {})
            }
        }
        assertDarkIcons(false, "dark theme, camera viewfinder")
        compose.runOnIdle { open = true }
        assertDarkIcons(false, "dark theme, QR sheet over the camera")
        compose.runOnIdle { open = false }
        assertDarkIcons(false, "dark theme, sheet closed back to the camera")
    }

    private fun bars(): WindowInsetsControllerCompat = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }

    /** The app-wide value the camera opens over (SystemBarsFollowTheme's, for the theme under test). */
    private fun setDarkIcons(dark: Boolean) = compose.runOnUiThread { bars().isAppearanceLightStatusBars = dark }

    /** Reads the window flag once the composition and its effects have settled. */
    private fun assertDarkIcons(
        expected: Boolean,
        what: String,
    ) = compose.runOnIdle {
        val actual = bars().isAppearanceLightStatusBars
        assertEquals("$what: isAppearanceLightStatusBars (dark icons) is $actual", expected, actual)
    }
}
