package app.msgr.android

import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.IntentFilter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.camera.CameraTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.13-ANDROID AC3: a QR code carrying a non-msgr https URL shows the URL in the chip with Copy only, and nothing
 * opens it, follows it or fetches it. Three independent boundaries, each its own assertion: (1) no intent — a blocking
 * Instrumentation.ActivityMonitor matching every activity start records zero hits through the chip's appearance, a tap
 * on its text and Copy (espresso-intents is not a dependency; the monitor is the platform's own hook); (2) no network —
 * MsgrHttp allows no interceptor (CLAUDE.md), so every network-capable seam of the QR path ([CameraQrLookupsRule] not
 * answering) FAILS and records its call, and none is called, while the recording TLS relay holds no request carrying
 * the URL; (3) Copy puts exactly the text on the clipboard, marked sensitive.
 */
@RunWith(AndroidJUnit4::class)
class CameraQrNonMsgrTest {
    private val camera = FakeCameraRule()
    private val lookups = CameraQrLookupsRule(answering = false)
    private val relay = TlsRegistrationServer(emptyMap())
    private val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var starts: Instrumentation.ActivityMonitor

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshSettingsRule())
            .around(camera)
            .around(lookups)
            .around(compose)

    @Before
    fun watchActivityStarts() {
        // A null filter matches every activity start; blocking means a matched start never actually leaves the app.
        starts = instrumentation.addMonitor(null as IntentFilter?, null, true)
    }

    @After
    fun stopWatching() = instrumentation.removeMonitor(starts)

    @Test
    fun aWebUrlShowsItsTextWithCopyOnlyAndIsNeverOpenedOrFetched() {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        camera.session.showQr(QrFixtures.WEB)

        compose.awaitNode(hasTestTag(CameraTags.QR_CHIP) and hasContentDescription("QR code found: ${QrFixtures.WEB}"))
        compose.onNode(hasText(QrFixtures.WEB)).assertExists()
        compose.onNode(hasTestTag(CameraTags.QR_CHIP) and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText(QrFixtures.WEB) and hasClickAction()).assertDoesNotExist()
        compose.onNode(described("Copy") and hasClickAction()).assertExists()

        compose.onNode(hasText(QrFixtures.WEB)).performClick()
        compose.onNode(described("Copy")).performClick()
        compose.waitForIdle()

        assertEquals("activity starts", 0, starts.hits)
        assertEquals("network-capable QR seams called", emptyList<String>(), lookups.calls.toList())
        val carried =
            relay.recorded.filter { "example.com" in "${it.requestUrl} ${it.headers} ${it.body.clone().readUtf8()}" }
        assertEquals("relay requests carrying the URL", 0, carried.size)
        val clip = primaryClip()
        assertEquals("copied text", QrFixtures.WEB, clip.first)
        assertTrue("the clip is not marked sensitive", clip.second)
    }

    /** The clipboard's first item and whether it is marked sensitive, read on the main thread. */
    private fun primaryClip(): Pair<String?, Boolean> {
        var result: Pair<String?, Boolean> = null to false
        instrumentation.runOnMainSync {
            val clip = targetContext().getSystemService(ClipboardManager::class.java)?.primaryClip
            val sensitive = clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
            result = clip?.getItemAt(0)?.text?.toString() to sensitive
        }
        return result
    }
}
