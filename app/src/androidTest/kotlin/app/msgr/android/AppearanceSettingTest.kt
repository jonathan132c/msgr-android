package app.msgr.android

import android.app.Activity
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.LightPalette
import app.msgr.core.settings.AppearanceSetting
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * MSGR-25.2-ANDROID AC1, AC3 and AC4 on the emulator, through MainActivity, the Settings tab's Appearance row and the
 * production theme wiring over msgr.db. The device's dark setting is pinned with `cmd uimode night`; the theme is
 * MEASURED from a capture (the dominant pixel must equal the exact palette background), and "immediately" / "live" is
 * checked apart from the colour: the same MainActivity instance and no further creation. AC2's real process kill is
 * AppearanceForceStopTest; AC4's real install-over upgrade is AppearanceUpgradeTest.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceSettingTest {
    private val compose = createEmptyComposeRule()
    private val night = SystemNightModeRule(night = false)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(night)
            .around(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val light = LightPalette.background.toArgb()
    private val dark = DarkPalette.background.toArgb()

    /** Runs [block] in a launched MainActivity, then asserts it was neither recreated nor replaced meanwhile. */
    private fun inOneActivity(block: (ActivityScenario<MainActivity>) -> Unit) {
        val creations = MainActivityCreations()
        creations.register()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val first = AtomicReference<Activity>()
                scenario.onActivity { first.set(it) }
                val createdAtLaunch = creations.count
                block(scenario)
                assertEquals("MainActivity was created again", createdAtLaunch, creations.count)
                scenario.onActivity { assertSame("MainActivity was replaced", first.get(), it) }
            }
        } finally {
            creations.unregister()
        }
    }

    private fun lightStatusBarIcons(scenario: ActivityScenario<MainActivity>): Boolean {
        val result = AtomicReference<Boolean>()
        scenario.onActivity { activity ->
            val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            result.set(bars.isAppearanceLightStatusBars)
        }
        return result.get()
    }

    private fun select(choice: Appearance) = compose.onNode(appearanceRow(choice)).performClick()

    private fun assertSelectedOnly(choice: Appearance) {
        Appearance.entries.forEach { option ->
            val row = compose.onNode(appearanceRow(option))
            if (option == choice) row.assertIsSelected() else row.assertIsNotSelected()
        }
    }

    @Test
    fun selectingLightWhileTheDeviceIsDarkSwitchesToTheLightThemeImmediately() {
        night.set(dark = true)
        inOneActivity { scenario ->
            compose.openAppearance()
            assertTrue("the device does not report night mode", deviceIsDark())
            compose.awaitScreenBackground(dark, "System under a dark device, before the pick")

            select(Appearance.Light)

            compose.awaitScreenBackground(light, "after picking Light with the device dark")
            assertSelectedOnly(Appearance.Light)
            assertEquals("stored appearance", "light", storedAppearanceRow())
            assertEquals("dark background pixels after Light", 0, compose.onRoot().captureToImage().countArgb(dark))
            assertTrue("status bar icons not dark on the picked light theme", lightStatusBarIcons(scenario))
            saveScreenshot("msgr-25-2-ac1-light-over-dark-device", compose.onRoot().captureToImage())
        }
    }

    @Test
    fun selectingDarkWhileTheDeviceIsLightSwitchesToTheDarkThemeImmediately() {
        inOneActivity { scenario ->
            compose.openAppearance()
            assertFalse("the device reports night mode", deviceIsDark())
            compose.awaitScreenBackground(light, "System under a light device, before the pick")

            select(Appearance.Dark)

            compose.awaitScreenBackground(dark, "after picking Dark with the device light")
            assertSelectedOnly(Appearance.Dark)
            assertEquals("stored appearance", "dark", storedAppearanceRow())
            assertEquals("light background pixels after Dark", 0, compose.onRoot().captureToImage().countArgb(light))
            assertFalse("status bar icons dark on the picked dark theme", lightStatusBarIcons(scenario))
            saveScreenshot("msgr-25-2-ac1-dark-over-light-device", compose.onRoot().captureToImage())
        }
    }

    @Test
    fun withSystemSavedTogglingTheDeviceDarkSettingSwitchesTheThemeLiveWithoutARelaunch() {
        runBlocking { msgrDb().privacy.setAppearance(AppearanceSetting.System) }
        inOneActivity { scenario ->
            compose.openAppearance()
            assertSelectedOnly(Appearance.System)
            assertEquals("stored appearance", "system", storedAppearanceRow())
            compose.awaitScreenBackground(light, "System, device light")

            night.set(dark = true)
            compose.awaitAppNightMode(dark = true)
            compose.awaitScreenBackground(dark, "System, after `cmd uimode night yes`")
            assertFalse("status bar icons stayed dark after the live switch", lightStatusBarIcons(scenario))

            night.set(dark = false)
            compose.awaitAppNightMode(dark = false)
            compose.awaitScreenBackground(light, "System, after `cmd uimode night no`")
            assertTrue("status bar icons stayed light after switching back", lightStatusBarIcons(scenario))
        }
    }

    @Test
    fun aFreshInstallShowsSystemSelectedAndFollowsTheDevice() {
        assertEquals("a fresh install has no appearance row", null, storedAppearanceRow())
        assertNoChoiceFollowsTheDevice("fresh install")
    }

    @Test
    fun anUpgradedInstallWithNoChoiceShowsSystemSelectedAndFollowsTheDevice() {
        // Data level only, written by THIS build: other settings rows, no appearance row (the settings table is free
        // key/value, so no migration exists or is needed), reopened as a new launch would. The real install-over of a
        // base APK is AppearanceUpgradeTest, driven by scripts/device/upgrade_install.py.
        runBlocking {
            val settings = msgrDb().settings
            settings.put(SettingKeys.IN_APP_SOUNDS, "false")
            settings.put(SettingKeys.READ_RECEIPTS, "true")
        }
        closeMsgrDb()
        assertEquals("the upgraded install has no appearance row", null, storedAppearanceRow())
        assertNoChoiceFollowsTheDevice("upgraded install")
        assertEquals("opening Appearance wrote nothing", null, storedAppearanceRow())
    }

    /** AC4's two observations, kept apart: System is the selected option, and the measured theme follows the device. */
    private fun assertNoChoiceFollowsTheDevice(install: String) {
        inOneActivity {
            compose.openAppearance()
            assertSelectedOnly(Appearance.System)
            compose.awaitScreenBackground(light, "$install, device light")
            night.set(dark = true)
            compose.awaitAppNightMode(dark = true)
            compose.awaitScreenBackground(dark, "$install, device dark")
            assertSelectedOnly(Appearance.System)
        }
    }
}
