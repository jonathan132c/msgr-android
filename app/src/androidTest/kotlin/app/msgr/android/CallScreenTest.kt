package app.msgr.android

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.call.CallActions
import app.msgr.android.ui.call.CallPhase
import app.msgr.android.ui.call.CallTags
import app.msgr.android.ui.call.CallUiState
import app.msgr.android.ui.call.SecureCallScreen
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The call screen (MSGR-8.2-ANDROID AC4) rendered from a fake connected call with relay forced: every named node exists
 * and is at least 44dp in both dimensions, the status line follows "Always relay calls", the controls reach their
 * actions, and the window is FLAG_SECURE while it shows.
 */
@RunWith(AndroidJUnit4::class)
class CallScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clicks = mutableListOf<String>()

    private val actions =
        object : CallActions {
            override fun onMinimize() {
                clicks += "minimize"
            }

            override fun onToggleMute() {
                clicks += "mute"
            }

            override fun onToggleCamera() {
                clicks += "camera"
            }

            override fun onLeave() {
                clicks += "leave"
            }

            override fun onAnswer() {
                clicks += "answer"
            }

            override fun onDecline() {
                clicks += "decline"
            }
        }

    private val connected =
        CallUiState(
            peerName = "Mara Okafor",
            phase = CallPhase.Connected,
            relayed = true,
            durationMs = 65_000,
        )

    private fun SemanticsNodeInteraction.assertTouchSize(): SemanticsNodeInteraction = assertIsDisplayed()
        .assertWidthIsAtLeast(44.dp)
        .assertHeightIsAtLeast(44.dp)

    @Test
    fun aConnectedRelayedCallShowsEveryNamedNodeAtFortyFourDp() {
        compose.setContent { MsgrTheme { SecureCallScreen(connected, actions) } }

        compose.onNodeWithText("Mara Okafor").assertTouchSize()
        compose.onNodeWithText("Encrypted · relayed").assertTouchSize()
        compose.onNodeWithContentDescription("Mute microphone").assertTouchSize()
        compose.onNodeWithContentDescription("Turn camera on").assertTouchSize()
        compose.onNodeWithContentDescription("Minimize call").assertTouchSize()
        compose.onNodeWithText("Leave").assertTouchSize()
        compose.onNodeWithText("1:05").assertIsDisplayed()
        compose.onNodeWithText("Camera off").assertIsDisplayed()
    }

    @Test
    fun withRelayOffTheStatusLineReadsEncrypted() {
        var state by mutableStateOf(connected)
        compose.setContent { MsgrTheme { SecureCallScreen(state, actions) } }
        compose.onNodeWithText("Encrypted · relayed").assertIsDisplayed()

        state = connected.copy(relayed = false)

        compose.onNodeWithText("Encrypted").assertIsDisplayed()
        compose.onNodeWithText("Encrypted · relayed").assertDoesNotExist()
    }

    @Test
    fun theWindowIsSecureWhileTheCallScreenShows() {
        compose.setContent { MsgrTheme { SecureCallScreen(connected, actions) } }
        compose.waitForIdle()

        var flags = 0
        compose.runOnUiThread { flags = compose.activity.window.attributes.flags }
        val secure = (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        assertTrue("FLAG_SECURE not set on the call screen: flags=$flags", secure)
    }

    @Test
    fun theControlsReachTheirActionsAndFollowMuteAndCamera() {
        var state by mutableStateOf(connected)
        compose.setContent { MsgrTheme { SecureCallScreen(state, actions) } }

        compose.onNodeWithContentDescription("Mute microphone").performClick()
        compose.onNodeWithContentDescription("Turn camera on").performClick()
        compose.onNodeWithContentDescription("Minimize call").performClick()
        compose.onNodeWithText("Leave").performClick()
        assertEquals("actions", listOf("mute", "camera", "minimize", "leave"), clicks)

        state = connected.copy(muted = true, cameraOn = true, remoteSpeaking = true)
        compose.onNodeWithContentDescription("Unmute microphone").assertTouchSize()
        compose.onNodeWithContentDescription("Turn camera off").assertTouchSize()
        compose.onNode(hasText("Mara · speaking")).assertIsDisplayed()
        compose.onNode(hasText("muted")).assertIsDisplayed()
    }

    @Test
    fun pictureInPictureShowsOnlyThePeersTile() {
        var state by mutableStateOf(connected)
        compose.setContent { MsgrTheme { SecureCallScreen(state, actions) } }
        compose.onNodeWithTag(CallTags.SELF_TILE).assertIsDisplayed()

        state = connected.copy(compact = true)

        compose.onNodeWithTag(CallTags.REMOTE_TILE).assertIsDisplayed()
        compose.onNodeWithTag(CallTags.SELF_TILE).assertDoesNotExist()
    }

    @Test
    fun aRingingCallOffersAnswerAndDecline() {
        compose.setContent {
            MsgrTheme { SecureCallScreen(connected.copy(phase = CallPhase.Incoming, video = true), actions) }
        }

        compose.onNodeWithText("Incoming video call").assertIsDisplayed()
        compose.onNodeWithText("Answer").assertTouchSize().performClick()
        compose.onNodeWithText("Decline").assertTouchSize().performClick()
        compose.onNodeWithText("Leave").assertDoesNotExist()
        assertEquals("actions", listOf("answer", "decline"), clicks)
    }
}
