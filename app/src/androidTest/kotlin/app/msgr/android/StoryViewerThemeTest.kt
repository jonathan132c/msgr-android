package app.msgr.android

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryViewerActions
import app.msgr.android.ui.stories.StoryViewerMedia
import app.msgr.android.ui.stories.StoryViewerScreen
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.stories.StoryViewerUi
import app.msgr.android.ui.stories.storiesUi
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryViewer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-11.184-ANDROID: the viewer follows the app's MsgrTheme (its dialog and menu are not restyled by a stock dark
 * scheme), and the header avatar draws the same per-owner tint as the owner's Stories tab row.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerThemeTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()

    @Test
    fun viewerContentSeesTheAppsMsgrColorScheme() {
        val video = viewerStories(now)[1].copy(
            text = null,
            attachment = SealedAttachment.of(ByteArray(0), "theme-video", contentType = "video/mp4").pointer,
        )
        val outside = AtomicReference<ColorScheme>()
        val inside = AtomicReference<ColorScheme>()
        compose.setContent {
            MsgrTheme {
                outside.set(MaterialTheme.colorScheme)
                StoryViewerScreen(
                    StoryViewerUi(selection(listOf(video), VIEWER_MARA), now, { 0f }, false),
                    StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                    media = StoryViewerMedia.Video,
                ) {
                    // The video slot composes inside the viewer's own theme scope, like its dialog and menu.
                    inside.set(MaterialTheme.colorScheme)
                }
            }
        }
        compose.waitForIdle()
        val viewer = assertNotNullAndGet("viewer scheme never composed", inside)
        val app = assertNotNullAndGet("app scheme never composed", outside)
        assertEquals("viewer primary ${viewer.primary}", MsgrColors.accent.toArgb(), viewer.primary.toArgb())
        assertEquals("viewer primary vs app", app.primary.toArgb(), viewer.primary.toArgb())
        assertEquals("viewer surface vs app", app.surface.toArgb(), viewer.surface.toArgb())
        assertEquals("viewer onSurface vs app", app.onSurface.toArgb(), viewer.onSurface.toArgb())
        assertEquals("viewer error vs app", app.error.toArgb(), viewer.error.toArgb())
    }

    @Test
    fun headerAvatarDrawsTheStoriesTabTintForAPersonAndAGroup() {
        val person = viewerStories(now)[1]
        val group = person.copy(timestamp = person.timestamp + 1, groupId = VIEWER_GROUP)
        val stories = listOf(person, group)
        val tab = storiesUi(stories, emptyList(), now, "ME").let { it.fresh + it.viewed }.associateBy { it.key }
        var rowId by mutableStateOf(VIEWER_GROUP)
        compose.setContent {
            MsgrTheme {
                StoryViewerScreen(
                    StoryViewerUi(selection(stories, rowId), now, { 0f }, false),
                    StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                )
            }
        }
        listOf(VIEWER_GROUP, VIEWER_MARA).forEach { key ->
            compose.runOnIdle { rowId = key }
            compose.waitForIdle()
            val expected = checkNotNull(tab[key]) { "no Stories tab row for $key in ${tab.keys}" }.tint
            val pixels = compose.onNode(hasTestTag(StoryViewerTags.AVATAR)).captureToImage().toPixelMap()
            // Top-centre band: inside the rounded tile, above the initials.
            val drawn = pixels[pixels.width / 2, pixels.height / 8]
            assertEquals("header tile for $key drew $drawn, the tab draws $expected", expected.toArgb(), drawn.toArgb())
        }
    }

    private fun selection(stories: List<StoredStory>, rowId: String) = checkNotNull(
        StoryViewer(StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Tenants Union" }), stories, rowId, now)
            .selection,
    ) { "no selection for $rowId" }

    private fun <T> assertNotNullAndGet(message: String, ref: AtomicReference<T>): T {
        val value = ref.get()
        assertNotNull(message, value)
        return value
    }
}
