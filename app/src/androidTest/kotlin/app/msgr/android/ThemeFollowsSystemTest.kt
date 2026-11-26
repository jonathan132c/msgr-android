package app.msgr.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-25.3-ANDROID AC1 and AC2 on the emulator, through MainActivity and the production theme wiring: no appearance
 * choice is saved (nothing stores one), the system dark setting is set with `cmd uimode night`, and the shell's
 * background is MEASURED from a capture — the dominant pixel colour must equal the exact palette token, so "not dark"
 * alone never passes. AC2 also counts MainActivity creations, so a theme that only changed because the activity was
 * recreated fails even though its colour is right.
 */
@RunWith(AndroidJUnit4::class)
class ThemeFollowsSystemTest {
    private val compose = createEmptyComposeRule()
    private val night = SystemNightModeRule(night = false)

    // The night mode is applied before anything launches and restored after everything closed.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(night)
            .around(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    /** The shell settled: the Chats tab is drawn (the tab bar waits for msgr.db, MSGR-11.154-ANDROID). */
    private fun awaitShell() = compose.awaitNode(hasText("Chats") and hasClickAction())

    private fun shellBackground(): Int = compose.onRoot().captureToImage().dominantArgb()

    /** Waits (bounded) until the measured shell background is [argb]; a recomposition is its own signal. */
    private fun awaitBackground(
        argb: Int,
        what: String,
    ) {
        var last = 0
        try {
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                last = shellBackground()
                last == argb
            }
        } catch (timeout: ComposeTimeoutException) {
            val message = "$what: shell background is #${Integer.toHexString(last)}, not #${Integer.toHexString(argb)}"
            throw AssertionError(message, timeout)
        }
    }

    @Test
    fun withTheSystemDarkSettingOffTheAppLaunchesInTheLightTheme() {
        seedConversations(ConversationFixture.conversation())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitShell()
            assertFalse("the device reports night mode after `cmd uimode night no`", deviceIsDark())
            awaitBackground(LightPalette.background.toArgb(), "system dark off")
            val image = compose.onRoot().captureToImage()
            assertEquals("dark background pixels on the light shell", 0, image.countArgb(DarkPalette.background.toArgb()))
            saveScreenshot("ac1-system-light", image)
            scenario.onActivity { activity ->
                val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                assertTrue("light status bar icons are not dark on the light theme", bars.isAppearanceLightStatusBars)
            }
        }
    }

    @Test
    fun withTheSystemDarkSettingOnTheAppLaunchesInTheDarkTheme() {
        night.set(dark = true)
        seedConversations(ConversationFixture.conversation())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitShell()
            assertTrue("the device does not report night mode after `cmd uimode night yes`", deviceIsDark())
            awaitBackground(DarkPalette.background.toArgb(), "system dark on")
            val image = compose.onRoot().captureToImage()
            assertEquals("light background pixels on the dark shell", 0, image.countArgb(LightPalette.background.toArgb()))
            saveScreenshot("ac1-system-dark", image)
            scenario.onActivity { activity ->
                val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                assertFalse("status bar icons are dark on the dark theme", bars.isAppearanceLightStatusBars)
            }
        }
    }

    @Test
    fun togglingTheSystemDarkSettingMidSessionSwitchesTheThemeLiveWithoutARelaunch() {
        seedConversations(ConversationFixture.conversation())
        val created = AtomicInteger()
        val app = targetContext().applicationContext as Application
        val counter = CreationCounter(created)
        app.registerActivityLifecycleCallbacks(counter)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitShell()
                awaitBackground(LightPalette.background.toArgb(), "before the toggle")
                val before = AtomicReference<Activity>()
                scenario.onActivity { before.set(it) }
                val createdBefore = created.get()
                saveScreenshot("ac2-before-toggle-light", compose.onRoot().captureToImage())

                night.set(dark = true)
                awaitBackground(DarkPalette.background.toArgb(), "after `cmd uimode night yes`")
                saveScreenshot("ac2-after-toggle-dark", compose.onRoot().captureToImage())

                // The without-a-relaunch half, observed apart from the colour: the same activity, never re-created.
                assertEquals("MainActivity was created again by the toggle", createdBefore, created.get())
                scenario.onActivity { now ->
                    assertSame("the toggle replaced MainActivity", before.get(), now)
                    val bars = WindowCompat.getInsetsController(now.window, now.window.decorView)
                    assertFalse("status bar icons stayed dark after the live switch", bars.isAppearanceLightStatusBars)
                }

                night.set(dark = false)
                awaitBackground(LightPalette.background.toArgb(), "after `cmd uimode night no`")
                assertEquals("MainActivity was created again by the second toggle", createdBefore, created.get())
            }
        } finally {
            app.unregisterActivityLifecycleCallbacks(counter)
        }
    }

    /** Counts MainActivity creations only. */
    private class CreationCounter(
        private val created: AtomicInteger,
    ) : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(
            activity: Activity,
            savedInstanceState: Bundle?,
        ) {
            if (activity is MainActivity) created.incrementAndGet()
        }

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(
            activity: Activity,
            outState: Bundle,
        ) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
