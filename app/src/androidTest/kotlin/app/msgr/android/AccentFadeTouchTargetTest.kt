package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.chatlist.NewMessageFab
import app.msgr.android.ui.contacts.FindContactsActions
import app.msgr.android.ui.contacts.FindContactsScreen
import app.msgr.android.ui.contacts.FindContactsTags
import app.msgr.android.ui.contacts.FindContactsUi
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.RequestBar
import app.msgr.android.ui.conversation.SafetyNumberGate
import app.msgr.android.ui.profile.ProfileActions
import app.msgr.android.ui.profile.ProfileScreen
import app.msgr.android.ui.profile.ProfileTags
import app.msgr.android.ui.profile.ProfileUiState
import app.msgr.android.ui.registration.RegistrationButton
import app.msgr.android.ui.restore.RestoreScreen
import app.msgr.android.ui.restore.RestoreUiState
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-27.11-ANDROID AC5, the layout half: every fade-filled button keeps the size it had before the fade (the same
 * height constant its modifier chain always set) and the platform's 48dp touch target, read from the semantics node's
 * TOUCH bounds (layout bounds widened to ViewConfiguration.minimumTouchTargetSize), in both themes. A button whose
 * conversion moved the clickable off the sized node, or changed its height, goes red here.
 */
@RunWith(AndroidJUnit4::class)
class AccentFadeTouchTargetTest {
    @get:Rule
    val compose = createComposeRule()

    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                MsgrTheme(dark = sceneDark) {
                    Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background).padding(INSET.dp)) { scene() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    /** Layout height equals [height] (the pre-change constant); touch height is that, widened to 48dp. */
    private fun assertSizeAndTarget(
        what: String,
        node: SemanticsNodeInteraction,
        height: Dp,
    ) {
        val bounds = node.fetchSemanticsNode().boundsInRoot
        assertEquals("$what layout height", height.value * compose.density.density, bounds.height, 1f)
        node.assertTouchHeightIsEqualTo(max(height, TOUCH_TARGET))
        assertTrue(
            "$what layout width ${bounds.width}px is below the 48dp touch target",
            bounds.width >= TOUCH_TARGET.value * compose.density.density - 1f,
        )
    }

    @Test
    fun everyFadeFilledButtonKeepsItsHeightAndA48dpTouchTargetInBothThemes() {
        listOf(true, false).forEach { dark ->
            val t = theme(dark)
            show(dark) { RestoreScreen(RestoreUiState(), onStart = {}, onInput = {}, onSubmit = {}, onSkip = {}) }
            assertSizeAndTarget("$t shared primary", compose.onNodeWithTag(BackupsTags.RESTORE_START), MsgrDimens.primaryButtonHeight)

            show(dark) { Box(Modifier.fillMaxWidth()) { RegistrationButton(text = "Continue", enabled = true) {} } }
            assertSizeAndTarget("$t registration", compose.onNodeWithText("Continue"), MinTouchTarget)

            show(dark) { NewMessageFab(onClick = {}) }
            val fab = compose.onNode(hasClickAction())
            assertSizeAndTarget("$t new message FAB", fab, MsgrDimens.fabSize)
            fab.assertTouchWidthIsEqualTo(MsgrDimens.fabSize)

            show(dark) { RequestBar(peerTitle = "Mara", actions = noConversationActions) }
            assertSizeAndTarget("$t request Accept", compose.onNodeWithTag(ConversationTags.REQUEST_ACCEPT), MinTouchTarget)

            show(dark) { SafetyNumberGate(peerTitle = "Mara", actions = noConversationActions) }
            assertSizeAndTarget(
                "$t safety-number Accept",
                compose.onNodeWithTag(ConversationTags.ACCEPT_SAFETY_NUMBER),
                MinTouchTarget,
            )

            show(dark) { ProfileScreen(ProfileUiState("Ada Lovelace", "Engines"), noProfileActions) }
            assertSizeAndTarget("$t profile Save", compose.onNodeWithTag(ProfileTags.SAVE), MinTouchTarget)

            show(dark) { FindContactsScreen(FindContactsUi.Denied, noFindContactsActions) }
            assertSizeAndTarget("$t find contacts Allow", compose.onNodeWithTag(FindContactsTags.ALLOW), MinTouchTarget)
        }
    }

    private val noConversationActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private val noProfileActions =
        object : ProfileActions {
            override fun onBack() = Unit

            override fun onName(value: String) = Unit

            override fun onAbout(value: String) = Unit

            override fun onChoosePhoto() = Unit

            override fun onRemovePhoto() = Unit

            override fun onSave() = Unit
        }

    private val noFindContactsActions =
        object : FindContactsActions {
            override fun onBack() = Unit

            override fun onAllowAccess() = Unit

            override fun onOpenSettings() = Unit

            override fun onRetry() = Unit

            override fun onOpen(aci: String) = Unit
        }

    private companion object {
        const val INSET = 16
        val TOUCH_TARGET = 48.dp
    }
}
