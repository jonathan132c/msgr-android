package app.msgr.android

import android.net.TrafficStats
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.MlKitFaceFinder
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * MSGR-31.9-ANDROID AC2, the no-network half: the on-device detector finds the fixture's two faces while a
 * [NetworkTapRule] is the process's proxy selector, and the tap saw NO request — not one to the relay, not one anywhere.
 * The positive control in the same test (a request that must be recorded and refused) pins the tap on its signal: a tap
 * that saw nothing would make "no request" pass for any code. The bundled-model half is the JVM FaceDetectorDependencyTest
 * over the merged manifest; traffic of the Play services process cannot be seen from here, so that claim rests on it.
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurNoNetworkTest {
    private val tap = NetworkTapRule()

    @get:Rule
    val rules: TestRule = tap

    @Test
    fun detectionOnTheFixtureFindsTwoFacesAndMakesNoRequest() {
        settlePushRegistration()
        val photo = BlurPixels.upright(CameraSendFixtures.twoFacesJpeg())
        val sent = TrafficStats.getUidTxBytes(Process.myUid())

        val found = runBlocking { withTimeout(DETECT_TIMEOUT_MS) { MlKitFaceFinder(timeoutMs = DETECT_TIMEOUT_MS).find(photo) } }
        val areas = checkNotNull(found) { "the detector failed or timed out" }

        val sentDuring = TrafficStats.getUidTxBytes(Process.myUid()) - sent
        assertEquals("faces found (bytes sent by this uid meanwhile: $sentDuring)", 2, areas.size)
        assertEquals("requests made while detecting", emptyList<java.net.URI>(), tap.requests)

        tap.positiveControl()
        assertTrue("the control is the only request the tap holds: ${tap.requests}", tap.requests.size == 1)
    }

    /**
     * The app's own FCM registration (MSGR-3.7: firebase-messaging's auto-init token fetch at process start, a Firebase
     * Installations request) runs on its own threads whatever the test does, and would land in the detection window.
     * Its token task is awaited to its end (a failure is expected: the placeholder config, and the tap refuses it), then
     * the tap is cleared, so what the window records is the detector's.
     */
    private fun settlePushRegistration() {
        try {
            Tasks.await(FirebaseMessaging.getInstance().token, PUSH_SETTLE_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (expected: ExecutionException) {
            // The registration failed: settled all the same, and its outcome is not this test's claim.
        }
        tap.clear()
    }

    private companion object {
        /** The first ML Kit run loads its model; the wait is bounded by this. */
        const val DETECT_TIMEOUT_MS = 60_000L

        /** How long the startup push registration may take to end before the test fails. */
        const val PUSH_SETTLE_TIMEOUT_S = 30L
    }
}
