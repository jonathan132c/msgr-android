package app.msgr.android

import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.conversation.ConversationTags
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-3.12-ANDROID over the real route and the real soft keyboard: the 84-row mixed-height conversation in msgr.db,
 * opened from the chat list in [MainActivity]'s edge-to-edge window, the keyboard raised and lowered through the
 * window's insets controller and dismissed with Back. Every wait is on the window's own inset state and the composer's
 * settled position, never a fixed sleep. A device image that shows no soft keyboard skips these by name;
 * [ConversationKeyboardTest] covers the same geometry with a stand-in keyboard everywhere.
 */
@RunWith(AndroidJUnit4::class)
class ConversationKeyboardRouteTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    /** Where the window's bottom obstruction begins (keyboard, else navigation bar), in window pixels. */
    private data class Obstruction(
        val keyboardVisible: Boolean,
        val top: Float,
    )

    private fun ActivityScenario<MainActivity>.obstruction(): Obstruction {
        var result = Obstruction(keyboardVisible = false, top = Float.MAX_VALUE)
        onActivity { activity ->
            val decor = activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            val ime = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
            val nav = insets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            result =
                Obstruction(
                    keyboardVisible = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true,
                    top = (decor.height - maxOf(ime, nav)).toFloat(),
                )
        }
        return result
    }

    private fun ActivityScenario<MainActivity>.secure(): Boolean {
        var secure = false
        onActivity { secure = (it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0 }
        return secure
    }

    private fun field(label: String): Span = compose.requireSpan(ConversationTags.COMPOSER_FIELD, label)

    /**
     * Waits (bounded) until the keyboard is [visible] per the window's insets and the composer has stopped moving
     * ([SETTLE_SAMPLES] identical positions in a row) where it belongs: above the keyboard when shown, back at
     * [restingBottom] (its position before any keyboard) when hidden. A timeout falls through to the caller's
     * assertions, which name what is wrong.
     */
    private fun ActivityScenario<MainActivity>.awaitSettled(
        visible: Boolean,
        restingBottom: Float,
    ) {
        var last: Float? = null
        var same = 0
        runCatching {
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                val window = obstruction()
                val bottom = compose.spanOf(ConversationTags.COMPOSER_FIELD)?.bottom
                same = if (bottom != null && bottom == last) same + 1 else 0
                last = bottom
                val placed =
                    when {
                        bottom == null -> false
                        visible -> bottom <= window.top + SUBPIXEL
                        else -> abs(bottom - restingBottom) <= SUBPIXEL
                    }
                window.keyboardVisible == visible && placed && same >= SETTLE_SAMPLES
            }
        }
    }

    /**
     * Focuses the composer with a tap and asks the window for the soft keyboard. Skips the test, by name, on an image
     * that never shows one (a hardware keyboard attached), rather than reporting a keyboard defect that is not there.
     */
    private fun ActivityScenario<MainActivity>.showKeyboard(restingBottom: Float) {
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performClick()
        onActivity {
            WindowCompat.getInsetsController(it.window, it.window.decorView).show(WindowInsetsCompat.Type.ime())
        }
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { obstruction().keyboardVisible } }
        assumeTrue("this device image shows no soft keyboard for the composer", obstruction().keyboardVisible)
        awaitSettled(visible = true, restingBottom = restingBottom)
    }

    private fun ActivityScenario<MainActivity>.hideKeyboard(restingBottom: Float) {
        onActivity {
            WindowCompat.getInsetsController(it.window, it.window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        awaitSettled(visible = false, restingBottom = restingBottom)
    }

    /** Back with the keyboard up dismisses the keyboard — and only the keyboard: the conversation stays open. */
    private fun ActivityScenario<MainActivity>.dismissKeyboardWithBack(restingBottom: Float) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        awaitSettled(visible = false, restingBottom = restingBottom)
        assertEquals("keyboard visible after Back", false, obstruction().keyboardVisible)
        compose.onNode(hasTestTag(ConversationTags.ROOT)).assertExists("Back closed the conversation, not the keyboard")
    }

    private fun openConversation() {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.message(MIXED_NEWEST)))
        compose.waitForIdle()
    }

    private fun ActivityScenario<MainActivity>.assertFollowingLatest(label: String) {
        compose.assertNewestAboveComposer(MIXED_NEWEST, field(label), obstruction().top, label)
    }

    /**
     * AC1 on the real keyboard: shown and hidden three times at the newest message; each time it settles, the last
     * bubble is fully above the composer and the composer above the keyboard (or the navigation bar). AC3: the
     * conversation holds FLAG_SECURE throughout.
     */
    @Test
    fun theRealKeyboardShownAndHiddenRepeatedlyAtTheNewestMessageKeepsTheLastBubbleAboveTheComposer() {
        seedMixedHeightConversation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            val resting = field("before any keyboard").bottom
            scenario.assertFollowingLatest("before any keyboard")

            repeat(ROUNDS) { round ->
                scenario.showKeyboard(resting)
                scenario.assertFollowingLatest("keyboard shown, round ${round + 1}")
                assertEquals("FLAG_SECURE with the keyboard up, round ${round + 1}", true, scenario.secure())
                scenario.hideKeyboard(resting)
                scenario.assertFollowingLatest("keyboard hidden, round ${round + 1}")
            }
            scenario.showKeyboard(resting)
            scenario.dismissKeyboardWithBack(resting)
            scenario.assertFollowingLatest("keyboard dismissed with Back")
            assertEquals("conversation: FLAG_SECURE", true, scenario.secure())
        }
    }

    /**
     * AC2 on the real keyboard: reading older messages, the keyboard raised and lowered, dismissed with Back, and the
     * reply bar added and cancelled with the keyboard up all leave the reference message within 8dp of its place above
     * the list's bottom edge, without jumping to the newest message.
     */
    @Test
    fun theRealKeyboardAndReplyBarWhileReadingHistoryKeepTheReferenceMessageInPlace() {
        seedMixedHeightConversation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            val resting = field("before any keyboard").bottom
            compose.scrollListToNode(ConversationTags.LIST, hasText(MIXED_HISTORY_TEXT))
            compose.waitForIdle()
            val reference = compose.captureReference()

            repeat(ROUNDS) { round ->
                scenario.showKeyboard(resting)
                compose.assertReferenceHeld(reference, MIXED_NEWEST, "keyboard shown, round ${round + 1}")
                scenario.hideKeyboard(resting)
                compose.assertReferenceHeld(reference, MIXED_NEWEST, "keyboard hidden, round ${round + 1}")
            }
            scenario.showKeyboard(resting)
            scenario.dismissKeyboardWithBack(resting)
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "keyboard dismissed with Back")

            scenario.showKeyboard(resting)
            compose.swipeToReply(reference.id)
            compose.awaitNode(hasText(REPLYING_TO, substring = true))
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "reply bar added, keyboard up")
            compose.onNodeWithContentDescription("Cancel reply").performClick()
            compose.waitForIdle()
            compose.onNode(hasText(REPLYING_TO, substring = true)).assertDoesNotExist()
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "reply bar cancelled, keyboard up")
            scenario.hideKeyboard(resting)
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "keyboard hidden after the reply bar")
            assertEquals("conversation: FLAG_SECURE", true, scenario.secure())
        }
    }

    /** The window must deliver IME insets without also panning the conversation out of the physical screen. */
    @Test
    fun readingHistoryWithARealKeyboardKeepsTheConversationWithinTheWindow() {
        seedMixedHeightConversation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            val resting = field("before any keyboard").bottom
            compose.scrollListToNode(ConversationTags.LIST, hasText(MIXED_HISTORY_TEXT))
            compose.waitForIdle()
            scenario.showKeyboard(resting)
            var decorTop = Int.MIN_VALUE
            var screenOffset = Int.MIN_VALUE
            var adjustment = Int.MIN_VALUE
            scenario.onActivity {
                val decor = it.window.decorView
                val screen = IntArray(2).also(decor::getLocationOnScreen)
                val window = IntArray(2).also(decor::getLocationInWindow)
                decorTop = screen[1]
                screenOffset = screen[1] - window[1]
                adjustment = it.window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
            }
            // The deprecated SDK flag still defines the manifest's adjustResize contract.
            @Suppress("DEPRECATION")
            val resizeMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            assertEquals("explicit IME resize mode", resizeMode, adjustment)
            assertEquals("fullscreen window shifted after keyboard", 0, decorTop)
            val root = compose.requireSpan(ConversationTags.ROOT, "physical window")
            assertEquals("conversation above physical screen", true, root.top + screenOffset >= 0)
            assertEquals("conversation below keyboard", true, root.bottom + screenOffset <= scenario.obstruction().top)
        }
    }

    /**
     * Emulator images report a hardware keyboard (the host's), and Android then keeps the soft keyboard down. For the
     * test's duration the device shows it anyway — the system setting "Show virtual keyboard" — and puts the setting
     * back afterwards, so these tests exercise a real keyboard inset rather than skipping.
     */
    private class SoftKeyboardWithHardKeyboardRule : ExternalResource() {
        private var previous: String? = null

        override fun before() {
            previous = shell("settings get secure $SETTING")
            shell("settings put secure $SETTING 1")
        }

        override fun after() {
            val restore = previous
            if (restore == null || restore == "null") {
                shell("settings delete secure $SETTING")
            } else {
                shell("settings put secure $SETTING $restore")
            }
        }

        /** Runs [command] as the shell user and waits for it by reading its output to the end. */
        private fun shell(command: String): String {
            val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText().trim() }
        }

        private companion object {
            const val SETTING = "show_ime_with_hard_keyboard"
        }
    }

    companion object {
        /**
         * Once for the class, before any activity exists: flipping the setting is a keyboard configuration change,
         * which would otherwise relaunch an activity a test is driving.
         */
        @get:ClassRule
        @JvmStatic
        val softKeyboard: ExternalResource = SoftKeyboardWithHardKeyboardRule()

        private const val ROUNDS = 3

        /** Consecutive identical composer positions (polled ~10ms apart) that count as settled. */
        private const val SETTLE_SAMPLES = 8
        private const val REPLYING_TO = "Replying to"
    }
}
