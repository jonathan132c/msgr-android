package app.msgr.android

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.LightPalette
import app.msgr.core.registration.DeviceCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-25.2-ANDROID AC2 over a REAL `am force-stop` (AppearanceSettingTest proves the live pick in one process).
 * scripts/device/force_stop_relaunch.py drives the halves from the host, `am force-stop app.msgr.android` between, with
 * the device's dark setting pinned OFF throughout, so a restored Dark is distinguishable from System:
 *
 * 1. `stage` — a registered, onboarded account on a fresh install (msgr.db deleted, no appearance row) opens Settings →
 *    Appearance (System selected, light shell), picks Dark, waits for the stored row "dark" and the measured dark
 *    background, publishes its pid, then holds the screen open until the host force-stops this very process.
 * 2. `verify` — in the new process (a different pid): msgr.db still holds "dark", the app launches in the dark theme
 *    with the device still light, and Settings → Appearance shows Dark selected.
 *
 * Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both. Both relays
 * are local TLS servers answering 404, so no real host is reached; every wait is on a node, row or pixel, bounded.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceForceStopTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(SystemNightModeRule(night = false))
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = TlsRegistrationServer(emptyMap()), verify = TlsRegistrationServer(emptyMap())))
            .around(AppLockRule())
            .around(compose)

    private val light = LightPalette.background.toArgb()
    private val dark = DarkPalette.background.toArgb()

    @Test
    fun stage() {
        credentialStore().clear()
        credentialStore().save(
            DeviceCredentials(SERVED_ACI, 1, "seeded-device-password"),
            seededIdentity.serialize(),
            4242,
        )
        check(credentialStore().markOnboardingComplete()) { "onboarding flag not committed" }
        MsgrSettingsStore.get(targetContext()).clearForTest()
        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.deleteForTest(targetContext()) } }
        pidFile().delete()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openAppearance()
            assertEquals("stored appearance on a fresh install", null, storedAppearanceRow())
            compose.onNode(appearanceRow(Appearance.System)).assertIsSelected()
            compose.awaitScreenBackground(light, "System under the light device, before the pick")

            compose.onNode(appearanceRow(Appearance.Dark)).performClick()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedAppearanceRow() == "dark" }
            compose.awaitScreenBackground(dark, "Dark picked, before the force-stop")
            // The host reads this pid, checks `pidof` lists it, and force-stops the app with Appearance still showing.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        assertFalse("the device reports night mode, so a dark launch would prove nothing", deviceIsDark())
        assertEquals("stored appearance after the force-stop", "dark", storedAppearanceRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            compose.awaitScreenBackground(dark, "the relaunched chat list with Dark restored")
            compose.openAppearance()
            compose.awaitNode(appearanceRow(Appearance.Dark))
            compose.onNode(appearanceRow(Appearance.Dark)).assertIsSelected()
            compose.awaitScreenBackground(dark, "the relaunched Appearance screen")
        }
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-25-2-force-stop.pid")
    }
}
