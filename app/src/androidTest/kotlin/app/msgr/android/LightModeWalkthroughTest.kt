package app.msgr.android

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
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
import org.junit.Assert.assertFalse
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
        // Every pixel but the accent-fade surfaces', whose light fade passes through the same colour (MSGR-27.14-ANDROID).
        val dark = image.argbOutside(DarkPalette.background.toArgb(), compose.accentFadeBounds())
        assertEquals("$surface still paints the dark background: $dark", 0, dark.count)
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

            // The New message bottom sheet, from the chat list's button. The sheet is its own window, which a Compose
            // capture of the activity misses, so both shots are of the whole display: the bare chat list first.
            compose.waitForIdle()
            val chatList = displayShot()
            compose.onNode(hasContentDescription("New message") and hasClickAction()).performClick()
            compose.awaitNode(hasTestTag(ChatListTags.NEW_MESSAGE_FIELD))
            val field = compose.onNodeWithTag(ChatListTags.NEW_MESSAGE_FIELD).fetchSemanticsNode().positionOnScreen
            val panelX = SAMPLE_X_PX
            val panelY = field.y.toInt() - SAMPLE_ABOVE_PX
            // Bounded wait for the sheet's window to finish entering: its panel colour where the sheet must be.
            var sheet = displayShot()
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                sheet = displayShot()
                sheet.getPixel(panelX, panelY) == LightPalette.surface.toArgb()
            }
            saveScreenshot("ac4-light-bottom-sheet", sheet.asImageBitmap())
            assertSheetLight(chatList, sheet, panelY)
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

    /** The whole display, every window composited (the sheet's own window included), as a readable bitmap. */
    private fun displayShot(): Bitmap {
        val shot = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) {
            "UiAutomation returned no screenshot"
        }
        return shot.copy(Bitmap.Config.ARGB_8888, false)
    }

    /**
     * The capture holds the sheet, not the bare chat list: it differs from [chatList], the screen behind the sheet is
     * dimmed by its scrim, and the panel at [panelY] (just above the field, inside the sheet) is the light surface
     * token — the chat list's own background is a different token — and carries legible ink below that row.
     */
    private fun assertSheetLight(
        chatList: Bitmap,
        sheet: Bitmap,
        panelY: Int,
    ) {
        assertFalse("the sheet capture is the bare chat list", sheet.sameAs(chatList))
        val behindY = sheet.height / BEHIND_SHEET_FRACTION
        val dimmed = wcagLuminance(sheet.getPixel(SAMPLE_X_PX, behindY))
        val bare = wcagLuminance(chatList.getPixel(SAMPLE_X_PX, behindY))
        assertTrue("no scrim behind the sheet: luminance $dimmed vs the bare chat list's $bare", dimmed < bare)
        val panel = sheet.getPixel(SAMPLE_X_PX, panelY)
        assertEquals(
            "the sheet's panel #${Integer.toHexString(panel)} is not the light surface",
            LightPalette.surface.toArgb(),
            panel,
        )
        assertTrue(
            "the light surface must differ from the chat list's background",
            panel != LightPalette.background.toArgb(),
        )
        val below = Bitmap.createBitmap(sheet, 0, panelY, sheet.width, sheet.height - panelY)
        val ink = below.asImageBitmap().bestContrastAgainst(panel)
        assertTrue("the sheet's most legible ink is only $ink:1", ink >= TEXT_CONTRAST)
    }

    private companion object {
        /** WCAG 1.4.3's body-text minimum. */
        const val TEXT_CONTRAST = 4.5

        /** A light panel: relative luminance of at least 0.7 (#DADADA and lighter). */
        const val LIGHT_LUMINANCE = 0.7

        /** Where the sheet's panel is sampled: 12 px in from its edge, 12 px above the field. */
        const val SAMPLE_X_PX = 12
        const val SAMPLE_ABOVE_PX = 12

        /** The scrim is sampled a fifth of the way down the display, above the sheet. */
        const val BEHIND_SHEET_FRACTION = 5
    }
}
