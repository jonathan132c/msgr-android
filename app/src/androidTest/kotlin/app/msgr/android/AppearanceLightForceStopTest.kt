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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-25.2-ANDROID AC2's Light half over a REAL `am force-stop` (review round 1: AppearanceForceStopTest proves only
 * Dark). The mirror image of that class, with the device's dark setting pinned ON throughout, so a restored Light is
 * distinguishable from System; scripts/device/force_stop_relaunch.py drives the halves, `am force-stop` between:
 *
 * 1. `stage` — a registered, onboarded account on a fresh install (msgr.db deleted, no appearance row) opens Settings →
 *    Appearance (System selected, dark shell), picks Light, waits for the stored row "light" and the measured light
 *    background, publishes its pid, then holds the screen open until the host force-stops this very process.
 * 2. `verify` — in the new process (a different pid): msgr.db still holds "light", the app launches in the light theme
 *    with the device still dark, and Settings → Appearance shows Light selected.
 *
 * The killed stage never restores the device's mode, so the night rule puts back light (the AVD's own mode) after
 * verify. Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceLightForceStopTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(SystemNightModeRule(night = true, restore = false))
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
            compose.awaitScreenBackground(dark, "System under the dark device, before the pick")

            compose.onNode(appearanceRow(Appearance.Light)).performClick()

            compose.waitUntil(ASYNC_TIMEOUT_MS) { storedAppearanceRow() == "light" }
            compose.awaitScreenBackground(light, "Light picked, before the force-stop")
            // The host reads this pid, checks `pidof` lists it, and force-stops the app with Appearance still showing.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        assertTrue("the device does not report night mode, so a light launch would prove nothing", deviceIsDark())
        assertEquals("stored appearance after the force-stop", "light", storedAppearanceRow())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            compose.awaitScreenBackground(light, "the relaunched chat list with Light restored")
            compose.openAppearance()
            compose.awaitNode(appearanceRow(Appearance.Light))
            compose.onNode(appearanceRow(Appearance.Light)).assertIsSelected()
            compose.awaitScreenBackground(light, "the relaunched Appearance screen")
        }
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-25-2-light-force-stop.pid")
    }
}
