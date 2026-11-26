package app.msgr.android

import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-25.3-ANDROID AC3 and AC4's screenshots, with the system dark setting off: a driven walkthrough of the chat list,
 * a conversation, its contact profile and Settings through MainActivity over msgr.db, then one bottom sheet (New
 * message) and one dialog (Block). Each surface is captured, saved as a PNG artifact, and MEASURED: its dominant colour
 * is a light palette token (never the dark background, whose exact pixel must not appear at all), and its most legible
 * ink reaches WCAG's 4.5:1 against that colour.
 */
@RunWith(AndroidJUnit4::class)
class LightModeWalkthroughTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SystemNightModeRule(night = false))
            .around(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val lightSurfaces = setOf(LightPalette.background.toArgb(), LightPalette.surface.toArgb())

    private fun tab(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    /** The surface's capture holds the light theme: a light token dominates, no dark background, legible ink. */
    private fun assertLight(
        surface: String,
        image: ImageBitmap,
    ) {
        saveScreenshot("ac3-light-$surface", image)
        val dominant = image.dominantArgb()
        assertTrue(
            "$surface is dominated by #${Integer.toHexString(dominant)}, not a light background/surface token",
            dominant in lightSurfaces,
        )
        assertEquals(
            "$surface still paints the dark background",
            0,
            image.countArgb(DarkPalette.background.toArgb()),
        )
        val ink = image.bestContrastAgainst(dominant)
        assertTrue("$surface's most legible ink is only $ink:1", ink >= TEXT_CONTRAST)
    }

    /** Waits (bounded) for a capture whose dominant colour is a light token, so a frame mid-transition is not judged. */
    private fun settledCapture(): ImageBitmap {
        compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.onRoot().captureToImage().dominantArgb() in lightSurfaces }
        return compose.onRoot().captureToImage()
    }

    @Test
    fun theMainSurfacesRenderLightWithLegibleText() {
        seedConversationFixture()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(tab("Chats"))
            compose.awaitNode(chatRow("mara"))
            assertLight("chat-list", settledCapture())

            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            compose.awaitNode(hasText("Did the draft agreement come through?", substring = true))
            assertLight("conversation", settledCapture())

            compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
            compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
            assertLight("contact-profile", settledCapture())

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitNode(tab("Settings"))
            compose.onNode(tab("Settings")).performClick()
            compose.awaitNode(heading("Settings"))
            assertLight("settings", settledCapture())
        }
    }

    @Test
    fun aBottomSheetAndADialogRenderLightWithLegibleControls() {
        seedConversationFixture()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(tab("Chats"))
            compose.awaitNode(chatRow("mara"))

            // The New message bottom sheet, from the chat list's button.
            compose.onNode(hasContentDescription("New message") and hasClickAction()).performClick()
            compose.awaitNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            val sheetWindow = isRoot() and hasAnyDescendant(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            compose.waitForIdle()
            val sheet = compose.onNode(sheetWindow).captureToImage()
            saveScreenshot("ac4-light-bottom-sheet", sheet)
            val fieldTop = compose.onNodeWithTag(ChatListTags.NEW_MESSAGE_FIELD).fieldTop()
            assertOverlayLight("New message sheet", sheet, fieldTop)
            // The sheet is its own dialog window: a BACK key reaches it, the activity's dispatcher would finish
            // MainActivity from the root Chats tab instead.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.awaitNoNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))

            // The Block confirmation dialog, from the contact profile.
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
            compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
            compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
            compose.awaitNode(hasTestTag(ContactProfileTags.BLOCK))
            compose.onNodeWithTag(ContactProfileTags.BLOCK).performScrollTo().performClick()
            compose.awaitNode(hasTestTag(ContactProfileTags.BLOCK_CONFIRM))
            compose.waitForIdle()
            val dialog = compose.onNode(isDialog()).captureToImage()
            saveScreenshot("ac4-light-dialog", dialog)
            val panel = dialog.dominantArgb()
            assertTrue(
                "the dialog's panel #${Integer.toHexString(panel)} is not light",
                wcagLuminance(panel) >= LIGHT_LUMINANCE,
            )
            val ink = dialog.bestContrastAgainst(panel)
            assertTrue("the dialog's most legible ink is only $ink:1", ink >= TEXT_CONTRAST)
            compose.onNodeWithTag(ContactProfileTags.BLOCK_CANCEL).performClick()
        }
    }

    /**
     * A sheet's window also holds the scrim over the screen behind it, so its panel colour is sampled just above the
     * field ([fieldTopPx], inside the sheet), then judged light, not a dark token, and carrying legible ink.
     */
    private fun assertOverlayLight(
        what: String,
        image: ImageBitmap,
        fieldTopPx: Int,
    ) {
        val pixels = image.toPixelMap()
        val y = (fieldTopPx - SAMPLE_ABOVE_PX).coerceIn(0, pixels.height - 1)
        val panel = pixels[SAMPLE_X_PX.coerceAtMost(pixels.width - 1), y].toArgb()
        assertTrue("$what's panel #${Integer.toHexString(panel)} is not light", wcagLuminance(panel) >= LIGHT_LUMINANCE)
        assertTrue(
            "$what's panel is a dark token",
            panel != DarkPalette.surface.toArgb() && panel != DarkPalette.background.toArgb(),
        )
        val ink = image.bestContrastAgainst(panel)
        assertTrue("$what's most legible ink is only $ink:1", ink >= TEXT_CONTRAST)
    }

    private fun SemanticsNodeInteraction.fieldTop(): Int = fetchSemanticsNode().boundsInWindow.top.toInt()

    private companion object {
        /** WCAG 1.4.3's body-text minimum. */
        const val TEXT_CONTRAST = 4.5

        /** A light panel: relative luminance of at least 0.7 (#DADADA and lighter). */
        const val LIGHT_LUMINANCE = 0.7

        /** Where the sheet's panel is sampled: 12 px in from its edge, 12 px above the field. */
        const val SAMPLE_X_PX = 12
        const val SAMPLE_ABOVE_PX = 12
    }
}
