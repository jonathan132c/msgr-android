package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.SystemBarsFollowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * MSGR-11.221-ANDROID: the camera chrome is always dark, so BOTH system bars' icons over it are light in either theme.
 * The window's controller STATE is the observable (a gesture-navigation image draws no three-button icons to sample):
 * `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars` (true = dark icons) read after each composition
 * settles, through the production CameraReviewRoute (CameraRoute calls the same CameraStatusBarIcons). The capture id
 * names no stored file, so the review shows its Failed state; the bars do not depend on the photo.
 */
@RunWith(AndroidJUnit4::class)
class CameraSystemBarsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val captureId = UUID.randomUUID().toString()

    @Test
    fun lightThemeCameraShowsLightIconsOnBothBarsAndRestoresThemWhenItLeaves() {
        setDarkIcons(true)
        var open by mutableStateOf(true)
        compose.setContent {
            MsgrTheme(dark = false) {
                if (open) CameraReviewRoute(captureId, onRetake = {}, onDiscarded = {}, onSent = {})
            }
        }
        assertDarkIcons(false, "light theme, camera review shown")
        compose.runOnIdle { open = false }
        assertDarkIcons(true, "light theme, camera review left")
    }

    @Test
    fun aLiveThemeSwitchUnderTheCameraKeepsLightIconsOnBothBars() {
        var dark by mutableStateOf(true)
        var open by mutableStateOf(true)
        compose.setContent {
            SystemBarsFollowTheme(compose.activity, dark)
            MsgrTheme(dark = dark) {
                if (open) CameraReviewRoute(captureId, onRetake = {}, onDiscarded = {}, onSent = {})
            }
        }
        assertDarkIcons(false, "dark theme, camera review shown")
        compose.runOnIdle { dark = false }
        assertDarkIcons(false, "switched to light under the camera review")
        compose.runOnIdle { open = false }
        assertDarkIcons(true, "light theme, camera review left after the switch")
    }

    private fun bars(): WindowInsetsControllerCompat = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }

    /** The app-wide value the camera opens over (SystemBarsFollowTheme's, for the light theme). */
    private fun setDarkIcons(dark: Boolean) = compose.runOnUiThread {
        bars().isAppearanceLightStatusBars = dark
        bars().isAppearanceLightNavigationBars = dark
    }

    /** Reads both bars' flags once the composition and its effects have settled. */
    private fun assertDarkIcons(
        expected: Boolean,
        what: String,
    ) = compose.runOnIdle {
        val status = bars().isAppearanceLightStatusBars
        val navigation = bars().isAppearanceLightNavigationBars
        assertEquals("$what: isAppearanceLightStatusBars (dark icons) is $status", expected, status)
        assertEquals("$what: isAppearanceLightNavigationBars (dark icons) is $navigation", expected, navigation)
    }
}
