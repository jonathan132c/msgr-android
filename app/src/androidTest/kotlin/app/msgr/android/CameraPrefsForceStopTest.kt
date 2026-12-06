package app.msgr.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.FlashMode
import app.msgr.core.registration.DeviceCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * MSGR-31.3-ANDROID AC6 over a REAL `am force-stop`, and AC5's launch sweep across a real process start.
 * scripts/device/force_stop_relaunch.py drives the halves from the host, `am force-stop app.msgr.android` between:
 *
 * 1. `stage` — a registered, onboarded account opens the camera from the chat list (fake camera, CAMERA answered
 *    granted), cycles Flash to Off and turns the grid on, waits until msgr.settings holds both, leaves a capture file
 *    in cacheDir/captures as a killed capture would, publishes its pid and holds the camera open until killed.
 * 2. `verify` — in the new process (a different pid): the left capture is gone before any camera opened (MsgrApp's
 *    start-up sweep), and the camera opens with Flash Off and the grid shown.
 *
 * Each half runs only under `-e msgr.forceStop <half>`; the gate's ordinary instrumented phase skips both.
 */
@RunWith(AndroidJUnit4::class)
class CameraPrefsForceStopTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(ForceStopPhaseRule())
            .around(CleanupAfterVerifyRule(pidFile()))
            .around(PhaseRelayRule(stage = TlsRegistrationServer(emptyMap()), verify = TlsRegistrationServer(emptyMap())))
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
        leftCapture().delete()
        installFakeCamera(FakeCameraSession())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCameraFromChatList()
            compose.awaitNode(described("Flash Auto (tap to change)"))
            compose.onNode(described("Flash Auto (tap to change)")).performClick()
            compose.onNode(described("Flash On (tap to change)")).performClick()
            compose.awaitNode(described("Flash Off (tap to change)"))
            compose.onNode(described("Show grid")).performClick()
            compose.awaitNode(hasTestTag(CameraTags.GRID))

            val settings = MsgrSettingsStore.get(targetContext())
            compose.waitUntil(ASYNC_TIMEOUT_MS) { settings.cameraFlash() == FlashMode.OFF.key && settings.cameraGrid() }
            // What a process killed mid-capture leaves: a file the next start must sweep.
            leftCapture().apply { parentFile?.mkdirs() }.writeBytes(byteArrayOf(1, 2, 3))
            // The host reads this pid, checks `pidof` lists it, and force-stops the app with the camera still open.
            publishPidAndAwaitForceStop(pidFile())
        }
    }

    @Test
    fun verify() {
        stagedPidOfAnotherProcess(pidFile())
        assertFalse("a capture left by the killed process survived the new process's start", leftCapture().exists())
        installFakeCamera(FakeCameraSession())
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openCameraFromChatList()
            compose.awaitNode(described("Flash Off (tap to change)"))
            compose.awaitNode(hasTestTag(CameraTags.GRID))
            compose.onNode(described("Hide grid")).assertExists()
            assertEquals("stored flash read by the new process", "off", MsgrSettingsStore.get(targetContext()).cameraFlash())
        }
    }

    private companion object {
        fun pidFile() = forceStopPidFile("msgr-31-3-force-stop.pid")

        fun leftCapture() = File(captureDir(), "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44")
    }
}
