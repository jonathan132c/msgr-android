package app.msgr.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.call.CallActions
import app.msgr.android.ui.call.CallPhase
import app.msgr.android.ui.call.CallScreen
import app.msgr.android.ui.call.CallUiState
import app.msgr.android.ui.stories.StoryViewerActions
import app.msgr.android.ui.stories.StoryViewerMedia
import app.msgr.android.ui.stories.StoryViewerScreen
import app.msgr.android.ui.stories.StoryViewerUi
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryViewer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-25.3-ANDROID AC4: the surfaces that used to be pinned dark (the call screen, the story viewer) render light under
 * the light theme. Each is composed in `MsgrTheme(dark = false)` — whatever the device's mode — captured, saved as a
 * PNG, and measured: a light colour dominates, no pixel is the old dark background, and its ink reaches 4.5:1.
 */
@RunWith(AndroidJUnit4::class)
class LightModeFormerlyDarkSurfacesTest {
    @get:Rule
    val compose = createComposeRule()

    private val callActions =
        object : CallActions {
            override fun onMinimize() = Unit

            override fun onToggleMute() = Unit

            override fun onToggleCamera() = Unit

            override fun onLeave() = Unit

            override fun onAnswer() = Unit

            override fun onDecline() = Unit
        }

    @Test
    fun theCallScreenRendersLightInLightMode() {
        val state =
            CallUiState(
                peerName = "Mara Okafor",
                phase = CallPhase.Connected,
                relayed = true,
                durationMs = 65_000,
            )
        compose.setContent { MsgrTheme(dark = false) { CallScreen(state, callActions) } }
        compose.waitForIdle()
        assertLight("ac4-light-call", compose.onRoot().captureToImage(), DarkPalette.callBackground)
    }

    @Test
    fun theStoryViewerRendersLightInLightMode() {
        val now = System.currentTimeMillis()
        val photo = viewerStories(now)[1].copy(
            text = null,
            attachment = SealedAttachment.of(ByteArray(0), "light-photo", contentType = "image/jpeg").pointer,
        )
        val stories = listOf(photo)
        val selection = checkNotNull(
            StoryViewer(StoryFormat.sections(stories, now, { "Mara Okafor" }, { "Group" }), stories, VIEWER_MARA, now)
                .selection,
        ) { "no selection for $VIEWER_MARA" }
        compose.setContent {
            MsgrTheme(dark = false) {
                StoryViewerScreen(
                    StoryViewerUi(selection, now, { 0.5f }, false),
                    StoryViewerActions({}, {}, {}, {}, {}, {}, {}),
                    media = StoryViewerMedia.Loading,
                )
            }
        }
        compose.waitForIdle()
        assertLight("ac4-light-story-viewer", compose.onRoot().captureToImage(), Color.Black)
    }

    private fun assertLight(
        name: String,
        image: ImageBitmap,
        formerDark: Color,
    ) {
        saveScreenshot(name, image)
        val dominant = image.dominantArgb()
        assertTrue(
            "$name is dominated by #${Integer.toHexString(dominant)}, luminance ${wcagLuminance(dominant)}",
            wcagLuminance(dominant) >= LIGHT_LUMINANCE,
        )
        assertEquals("$name still paints its old dark background", 0, image.countArgb(formerDark.toArgb()))
        val ink = image.bestContrastAgainst(dominant)
        assertTrue("$name's most legible ink is only $ink:1", ink >= TEXT_CONTRAST)
    }

    private companion object {
        const val TEXT_CONTRAST = 4.5
        const val LIGHT_LUMINANCE = 0.7
    }
}
