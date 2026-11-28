package app.msgr.android

import android.os.Process
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.AppearanceMirror
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.DarkPalette
import app.msgr.android.ui.theme.LightPalette
import app.msgr.core.registration.DeviceCredentials
import app.msgr.core.settings.SettingKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * MSGR-25.2-ANDROID AC4's upgrade half over a REAL install-over (AppearanceSettingTest's upgrade case is data-level
 * only). scripts/device/upgrade_install.py drives the halves from the host:
 *
 * 1. `stage` — runs inside the BASE build (the PR's merge-base, which has no Appearance setting): a registered,
 *    onboarded account on a fresh install launches the old MainActivity to Chats, writes In-app sounds off and Read
 *    receipts on through the old build's msgr.db, publishes its pid and closes msgr.db. It references only APIs the base
 *    already had (no Appearance type, tag or route), since the old app's classes answer it.
 * 2. the host installs the current app-debug.apk over it with `adb install -r` — no `pm clear`, firstInstallTime kept.
 * 3. `verify` — in the upgraded app, a new process: no AppearanceMirror copy and no appearance row exist, the In-app
 *    sounds row the old build wrote survived, Settings → Appearance shows System selected, the measured theme follows
 *    the device light then dark, and still nothing was stored.
 *
 * Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both. Both relays
 * are local TLS servers answering 404, so no real host is reached; every wait is on a node, row or pixel, bounded.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceUpgradeTest {
    private val compose = createEmptyComposeRule()
    private val night = SystemNightModeRule(night = false)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(night)
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = TlsRegistrationServer(emptyMap()), verify = TlsRegistrationServer(emptyMap())))
            .around(AppLockRule())
            .around(compose)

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
            compose.awaitNode(heading("Chats"))
        }
        runBlocking {
            val settings = msgrDb().settings
            settings.put(SettingKeys.IN_APP_SOUNDS, "false")
            settings.put(SettingKeys.READ_RECEIPTS, "true")
        }
        assertEquals("the base build wrote no appearance row", null, storedSetting(SettingKeys.APPEARANCE))
        closeMsgrDb()
        // The pid of this, the base build's, process: `verify` asserts it runs in another one.
        val partial = File(pidFile().parentFile, "${pidFile().name}.partial")
        partial.writeText(Process.myPid().toString())
        check(partial.renameTo(pidFile())) { "could not publish ${pidFile()}" }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        assertEquals("the upgraded install carries an AppearanceMirror copy", null, AppearanceMirror.read(targetContext()))
        assertEquals("the upgraded install has an appearance row", null, storedAppearanceRow())
        assertEquals("the base build's In-app sounds row", "false", storedSetting(SettingKeys.IN_APP_SOUNDS))
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openAppearance()
            assertSelectedOnly(Appearance.System)
            compose.awaitScreenBackground(LightPalette.background.toArgb(), "upgraded install, device light")
            night.set(dark = true)
            compose.awaitAppNightMode(dark = true)
            compose.awaitScreenBackground(DarkPalette.background.toArgb(), "upgraded install, device dark")
            assertSelectedOnly(Appearance.System)
        }
        assertEquals("opening Appearance wrote an appearance row", null, storedAppearanceRow())
    }

    private fun assertSelectedOnly(choice: Appearance) {
        Appearance.entries.forEach { option ->
            val row = compose.onNode(appearanceRow(option))
            if (option == choice) row.assertIsSelected() else row.assertIsNotSelected()
        }
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-25-2-upgrade.pid")

        /** msgr.db's stored [key] row; in `stage` this is the BASE build's SettingsDao answering. */
        fun storedSetting(key: String): String? = runBlocking { msgrDb().settings.values.first()[key] }
    }
}
