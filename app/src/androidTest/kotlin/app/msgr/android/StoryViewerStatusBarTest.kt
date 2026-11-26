package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryViewerActions
import app.msgr.android.ui.stories.StoryViewerScreen
import app.msgr.android.ui.stories.StoryViewerUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.SystemBarsFollowTheme
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StorySelection
import app.msgr.core.stories.StoryViewer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.188-ANDROID: in light mode a TEXT story's header is the white chrome over a black scrim on the author's
 * saturated colour, so the status-bar icons over it must be light too. The window's MEASURED
 * `isAppearanceLightStatusBars` (true = dark icons) is read after each composition settles: light icons while a text
 * story shows in light mode, dark icons again over a photo, the pre-viewer value back once the viewer leaves, and no
 * change in the dark theme. The live-toggle case composes the production [SystemBarsFollowTheme] above the viewer, as
 * MainActivity does, so the app-wide rule re-running on a theme switch cannot clobber the viewer's override.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerStatusBarTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = System.currentTimeMillis()
    private val text = viewerStories(now)[1]
    private val photo = text.copy(
        text = null,
        attachment = SealedAttachment.of(ByteArray(0), "status-bar-photo", contentType = "image/jpeg").pointer,
    )

    @Test
    fun lightThemeTextStoryShowsLightStatusBarIconsAndRestoresThemWhenTheViewerLeaves() {
        setDarkIcons(true)
        var story by mutableStateOf(text)
        var open by mutableStateOf(true)
        compose.setContent {
            MsgrTheme(dark = false) { if (open) Viewer(story) }
        }
        assertDarkIcons(false, "light theme, text story")
        compose.runOnIdle { story = photo }
        assertDarkIcons(true, "light theme, photo story")
        compose.runOnIdle { story = text }
        assertDarkIcons(false, "light theme, back to a text story")
        compose.runOnIdle { open = false }
        assertDarkIcons(true, "light theme, viewer closed")
    }

    @Test
    fun darkThemeKeepsLightStatusBarIconsForEveryStory() {
        setDarkIcons(false)
        var story by mutableStateOf(text)
        var open by mutableStateOf(true)
        compose.setContent {
            MsgrTheme(dark = true) { if (open) Viewer(story) }
        }
        assertDarkIcons(false, "dark theme, text story")
        compose.runOnIdle { story = photo }
        assertDarkIcons(false, "dark theme, photo story")
        compose.runOnIdle { open = false }
        assertDarkIcons(false, "dark theme, viewer closed")
    }

    @Test
    fun aLiveThemeSwitchUnderAnOpenTextStoryKeepsLightStatusBarIcons() {
        var dark by mutableStateOf(true)
        var story by mutableStateOf(text)
        var open by mutableStateOf(true)
        compose.setContent {
            SystemBarsFollowTheme(compose.activity, dark)
            MsgrTheme(dark = dark) { if (open) Viewer(story) }
        }
        assertDarkIcons(false, "dark theme, text story")
        compose.runOnIdle { dark = false }
        assertDarkIcons(false, "switched to light under a text story")
        compose.runOnIdle { story = photo }
        assertDarkIcons(true, "light theme, photo story")
        compose.runOnIdle { story = text }
        compose.runOnIdle { dark = true }
        assertDarkIcons(false, "switched back to dark under a text story")
        compose.runOnIdle { dark = false }
        compose.runOnIdle { open = false }
        assertDarkIcons(true, "light theme, viewer closed after the switches")
    }

    @Composable
    private fun Viewer(story: StoredStory) {
        StoryViewerScreen(
            StoryViewerUi(selection(story), now, { 0f }, false),
            StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
        )
    }

    private fun selection(story: StoredStory): StorySelection {
        val stories = listOf(story)
        val sections = StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Tenants Union" })
        return checkNotNull(StoryViewer(sections, stories, VIEWER_MARA, now).selection) { "no selection for $VIEWER_MARA" }
    }

    private fun bars(): WindowInsetsControllerCompat = compose.activity.window.let { WindowCompat.getInsetsController(it, it.decorView) }

    /** The app-wide value the viewer opens over (SystemBarsFollowTheme's, for the theme under test). */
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
