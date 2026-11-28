package app.msgr.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.msgr.android.ui.appearance.AppearanceTags
import app.msgr.android.ui.theme.Appearance
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

// MSGR-25.2-ANDROID: shared by the Appearance tests (and, MSGR-11.199-ANDROID, ThemeFollowsSystemTest's wait).

/** A radio row of the Appearance screen, once the stored choice has loaded (rows are disabled until then). */
fun appearanceRow(choice: Appearance): SemanticsMatcher = hasTestTag(AppearanceTags.option(choice)) and isEnabled()

/** From the shell: Settings tab → "Appearance" row → the Appearance screen with its stored choice loaded. */
fun ComposeTestRule.openAppearance() {
    awaitNode(heading("Chats"))
    // MSGR-11.154-ANDROID: the bar draws no tab until msgr.db's Stories switch is read, so await the tab itself.
    awaitNode(tabNode("Settings"))
    onNode(tabNode("Settings")).performClick()
    awaitNode(hasTestTag(AppearanceTags.SETTINGS_APPEARANCE_ROW))
    onNode(hasTestTag(AppearanceTags.SETTINGS_APPEARANCE_ROW)).performClick()
    awaitNode(heading("Appearance"))
    awaitNode(appearanceRow(Appearance.System))
}

/** Asserts [choice] is the one Appearance row drawn selected (the stored choice must have loaded). */
fun ComposeTestRule.assertSelectedOnly(choice: Appearance) {
    Appearance.entries.forEach { option ->
        val row = onNode(appearanceRow(option))
        if (option == choice) row.assertIsSelected() else row.assertIsNotSelected()
    }
}

/** msgr.db's stored appearance row, or null while none was ever written. */
fun storedAppearanceRow(): String? = runBlocking { msgrDb().settings.values.first()[SettingKeys.APPEARANCE] }

/** The colour most pixels of the screen have: its measured background. */
fun ComposeTestRule.screenBackground(): Int = onRoot().captureToImage().dominantArgb()

/**
 * The bound for a re-theme to reach the screen: the configuration change (or msgr.db write), the recomposition, a new
 * frame and a full-screen capture. Review round 3: on a cold-booted, unsettled Play emulator (the verify runs') the
 * app's render thread logged frames 23 s apart while `cmd uimode night yes` had already reached system_server and the
 * launcher, so the 10 s [ASYNC_TIMEOUT_MS] expired before the dark frame was drawn — on the gate's managed device the
 * same tests pass. A correct background ends the wait at once; only a real miss costs the full bound.
 */
val THEME_SWITCH_TIMEOUT_MS: Long = maxOf(ASYNC_TIMEOUT_MS, 60_000L)

/**
 * Waits (bounded) until the app's own configuration reports night mode [dark]: the device toggle's signal, read where
 * MainActivity's `isSystemInDarkTheme` reads it, so a theme wait after it measures drawing, not delivery.
 */
fun ComposeTestRule.awaitAppNightMode(dark: Boolean) {
    try {
        waitUntil(THEME_SWITCH_TIMEOUT_MS) { deviceIsDark() == dark }
    } catch (timeout: ComposeTimeoutException) {
        throw AssertionError("the app's configuration never reported night mode $dark", timeout)
    }
}

/**
 * Waits (bounded by [timeoutMs]) until the measured screen background is [argb]; each recomposition is its own signal.
 * ThemeFollowsSystemTest passes its own 10 s [ASYNC_TIMEOUT_MS] bound.
 */
fun ComposeTestRule.awaitScreenBackground(
    argb: Int,
    what: String,
    timeoutMs: Long = THEME_SWITCH_TIMEOUT_MS,
) {
    var last = 0
    try {
        waitUntil(timeoutMs) {
            last = screenBackground()
            last == argb
        }
    } catch (timeout: ComposeTimeoutException) {
        val message =
            "$what: screen background is #${Integer.toHexString(last)}, not #${Integer.toHexString(argb)} " +
                "(app configuration night mode: ${deviceIsDark()})"
        throw AssertionError(message, timeout)
    }
}

/** Counts MainActivity creations while registered, so a theme change caused by a recreation is caught. */
class MainActivityCreations : Application.ActivityLifecycleCallbacks {
    private val created = AtomicInteger()
    private val app = targetContext().applicationContext as Application

    /** MainActivity creations since [register]. */
    val count: Int get() = created.get()

    fun register() = app.registerActivityLifecycleCallbacks(this)

    fun unregister() = app.unregisterActivityLifecycleCallbacks(this)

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
