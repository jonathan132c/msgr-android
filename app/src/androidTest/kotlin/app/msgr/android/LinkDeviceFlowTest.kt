package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.devices.LinkDeviceRoute
import app.msgr.android.ui.devices.LinkedDevicesTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.devices.LinkResult
import app.msgr.core.devices.ProvisioningTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.ecc.ECKeyPair
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * The link flow (MSGR-7.2-ANDROID) through the scanner seam — no camera: a code that is not a link code keeps the
 * viewfinder and says so; a valid one opens the confirm screen under FLAG_SECURE with the device-name field defaulting
 * to "New device"; "Link this device" links exactly the scanned target with the typed name (MSGR-11.31), and a 409
 * shows "You already have 5 devices".
 */
@RunWith(AndroidJUnit4::class)
class LinkDeviceFlowTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule()).around(compose)

    private val onScanned = AtomicReference<(String) -> Unit>()
    private val linked = CopyOnWriteArrayList<ProvisioningTarget>()
    private val names = CopyOnWriteArrayList<String>()
    private val newDeviceKey = ECKeyPair.generate().publicKey.serialize()
    private val code =
        "msgr://link?address=abc123&key=" + Base64.getUrlEncoder().withoutPadding().encodeToString(newDeviceKey)

    private val fakeScanner: @Composable ((String) -> Unit) -> Unit = { callback -> onScanned.set(callback) }

    /** Shows the route; the n-th link call answers `answers[n]` (the last answer repeats). */
    private fun showRoute(vararg answers: LinkResult?) {
        compose.setContent {
            MsgrTheme {
                LinkDeviceRoute(
                    onBack = {},
                    onLinked = {},
                    lifecycleOwner = compose.activity,
                    scanner = fakeScanner,
                    link = { _, target, name ->
                        names += name
                        linked += target
                        answers[minOf(linked.size - 1, answers.lastIndex)]
                    },
                )
            }
        }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { onScanned.get() != null }
    }

    private fun linkCode(address: String, key: ByteArray): String = "msgr://link?address=$address&key=" +
        Base64.getUrlEncoder().withoutPadding().encodeToString(key)

    private fun scan(text: String) {
        compose.runOnUiThread { onScanned.get().invoke(text) }
    }

    @Test
    fun aCodeThatIsNotALinkCodeKeepsTheScannerAndSaysSo() {
        showRoute(LinkResult.Linked)

        scan("https://example.com/not-a-link")

        compose.awaitNode(hasTestTag(LinkedDevicesTags.SCAN_INVALID))
        compose.onNode(hasTestTag(LinkedDevicesTags.SCAN_ROOT)).assertExists()
        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM_ROOT)).assertDoesNotExist()
    }

    @Test
    fun aValidCodeOpensTheSecureConfirmScreenAndLinksTheScannedTarget() {
        showRoute(LinkResult.Linked)
        assertFalse("the scanner page set FLAG_SECURE", compose.activity.isWindowSecure())

        scan(code)

        compose.awaitNode(heading("Link this device?"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.activity.isWindowSecure() }
        assertTrue("confirm screen: FLAG_SECURE not set", compose.activity.isWindowSecure())
        compose.onNode(hasTestTag(LinkedDevicesTags.DEVICE_NAME) and hasText("New device")).assertExists()
        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM) and hasText("Link this device")).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { linked.isNotEmpty() }
        assertEquals("linked targets", listOf(ProvisioningTarget("abc123", newDeviceKey)), linked.toList())
        assertEquals("device names", listOf("New device"), names.toList())
    }

    @Test
    fun theTypedDeviceNameIsHandedToTheLink() {
        showRoute(LinkResult.Linked)
        scan(code)
        compose.awaitNode(hasTestTag(LinkedDevicesTags.DEVICE_NAME))

        compose.onNode(hasTestTag(LinkedDevicesTags.DEVICE_NAME)).performTextReplacement("Work laptop")
        compose.awaitNode(hasTestTag(LinkedDevicesTags.DEVICE_NAME) and hasText("Work laptop"))
        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM)).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { names.isNotEmpty() }
        assertEquals("device names", listOf("Work laptop"), names.toList())
    }

    @Test
    fun aFullAccountShowsYouAlreadyHave5Devices() {
        showRoute(LinkResult.LimitReached)
        scan(code)
        compose.awaitNode(hasTestTag(LinkedDevicesTags.CONFIRM))

        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM)).performClick()

        compose.awaitNode(hasText("You already have 5 devices"))
    }

    @Test
    fun aFailedLinkReturnsToTheScannerAndTheRetryLinksTheFreshCode() {
        showRoute(null, LinkResult.Linked)
        scan(code)
        compose.awaitNode(hasTestTag(LinkedDevicesTags.CONFIRM))

        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM)).performClick()

        compose.awaitNode(hasTestTag(LinkedDevicesTags.SCAN_ROOT))
        compose.awaitNode(hasTestTag(LinkedDevicesTags.SCAN_NOTICE) and hasText("fresh code", substring = true))
        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM_ROOT)).assertDoesNotExist()

        val freshKey = ECKeyPair.generate().publicKey.serialize()
        scan(linkCode("fresh456", freshKey))
        compose.awaitNode(hasTestTag(LinkedDevicesTags.CONFIRM))
        compose.onNode(hasTestTag(LinkedDevicesTags.CONFIRM)).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { linked.size == 2 }
        assertEquals(
            "linked targets",
            listOf(ProvisioningTarget("abc123", newDeviceKey), ProvisioningTarget("fresh456", freshKey)),
            linked.toList(),
        )
    }
}
