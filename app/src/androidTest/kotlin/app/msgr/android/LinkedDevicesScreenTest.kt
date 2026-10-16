package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.devices.LinkedDevicesActions
import app.msgr.android.ui.devices.LinkedDevicesRoute
import app.msgr.android.ui.devices.LinkedDevicesScreen
import app.msgr.android.ui.devices.LinkedDevicesTags
import app.msgr.android.ui.devices.LinkedDevicesUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.devices.LinkedDevice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Settings → Privacy → Linked devices (MSGR-7.2-ANDROID AC5) over a TLS MockWebServer playing msgr-server's device
 * routes: two devices show "Linked devices 2 of 5", a "This phone" row with no Unlink and a row with Unlink; Unlink and
 * its confirm record DELETE /v1/devices/2 and the title becomes "Linked devices 1 of 5". At five devices "Link a
 * device" is disabled with "Limit reached". Every wait is on the node or request itself, never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class LinkedDevicesScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val server = TlsDevicesServer(listOf(1, 2))

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(server)
            .around(compose)

    @Test
    fun twoDevicesShowTheCountThisPhoneAndUnlinkAndUnlinkingDeletesDevice2() {
        compose.setContent { MsgrTheme { LinkedDevicesRoute(onBack = {}, onLink = {}) } }

        compose.awaitNode(heading("Linked devices 2 of 5"))
        compose.onNode(hasText("This phone") and hasAnyAncestor(hasTestTag(LinkedDevicesTags.row(1)))).assertExists()
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.unlink(1))).assertCountEquals(0)
        compose.onNode(hasTestTag(LinkedDevicesTags.unlink(2))).assertHeightIsAtLeast(44.dp).performClick()
        compose.awaitNode(hasTestTag(LinkedDevicesTags.UNLINK_CONFIRM))
        compose.onNode(hasTestTag(LinkedDevicesTags.UNLINK_CONFIRM)).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { server.recorded.any { it.method == "DELETE" } }
        val deletes = server.recorded.filter { it.method == "DELETE" }.map { "${it.method} ${it.path}" }
        assertEquals("DELETE requests", listOf("DELETE /v1/devices/2"), deletes)
        compose.awaitNode(heading("Linked devices 1 of 5"))
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.row(2))).assertCountEquals(0)
    }

    @Test
    fun cancellingTheConfirmDialogSendsNothing() {
        compose.setContent { MsgrTheme { LinkedDevicesRoute(onBack = {}, onLink = {}) } }
        compose.awaitNode(heading("Linked devices 2 of 5"))

        compose.onNode(hasTestTag(LinkedDevicesTags.unlink(2))).performClick()
        compose.awaitNode(hasTestTag(LinkedDevicesTags.UNLINK_CANCEL))
        compose.onNode(hasTestTag(LinkedDevicesTags.UNLINK_CANCEL)).performClick()
        compose.waitForIdle()

        compose.onAllNodes(hasTestTag(LinkedDevicesTags.UNLINK_CONFIRM)).assertCountEquals(0)
        assertEquals("DELETE requests", 0, server.recorded.count { it.method == "DELETE" })
        compose.onNode(heading("Linked devices 2 of 5")).assertExists()
    }

    @Test
    fun atFiveDevicesLinkADeviceIsDisabledWithLimitReached() {
        val five = (1..5).map { LinkedDevice(it, "Device $it", 0, 0) }
        val actions =
            object : LinkedDevicesActions {
                override fun onBack() = Unit

                override fun onUnlink(device: LinkedDevice) = Unit

                override fun onLink() = Unit
            }
        compose.setContent {
            MsgrTheme { LinkedDevicesScreen(state = LinkedDevicesUiState(five, now = 0), actions = actions) }
        }

        compose.onNode(heading("Linked devices 5 of 5")).assertExists()
        compose.onNode(hasTestTag(LinkedDevicesTags.LINK)).assertIsNotEnabled()
        compose.onNode(hasText("Limit reached")).assertExists()
    }

    /** Records "Try again" taps (MSGR-11.31); every other action is a no-op. */
    private class RetryActions : LinkedDevicesActions {
        val retries = AtomicInteger()

        override fun onBack() = Unit

        override fun onUnlink(device: LinkedDevice) = Unit

        override fun onLink() = Unit

        override fun onRetry() {
            retries.incrementAndGet()
        }
    }

    @Test
    fun whileTheFirstListLoadsTheScreenShowsASpinnerNoCountAndWhyLinkIsDisabled() {
        compose.setContent {
            MsgrTheme { LinkedDevicesScreen(LinkedDevicesUiState(devices = null, now = 0), RetryActions()) }
        }

        compose.onNode(hasTestTag(LinkedDevicesTags.LOADING)).assertExists()
        compose.onNode(heading("Linked devices")).assertExists()
        compose.onAllNodes(hasText("1 of 5", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.LOAD_FAILED)).assertCountEquals(0)
        compose.onNode(hasTestTag(LinkedDevicesTags.LINK)).assertIsNotEnabled()
        val reason = hasText("once your devices have loaded", substring = true)
        compose.onNode(hasTestTag(LinkedDevicesTags.LINK_REASON) and reason).assertExists()
    }

    @Test
    fun aFailedFirstLoadSaysSoAndTryAgainAsksForTheListAgain() {
        val actions = RetryActions()
        val state = LinkedDevicesUiState(devices = null, now = 0, notice = "unused", loadFailed = true)
        compose.setContent { MsgrTheme { LinkedDevicesScreen(state, actions) } }

        compose.onNode(hasTestTag(LinkedDevicesTags.LOAD_FAILED)).assertExists()
        compose.onNode(hasText("Could not load your devices", substring = true)).assertExists()
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.LOADING)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(LinkedDevicesTags.NOTICE)).assertCountEquals(0)
        compose.onNode(hasTestTag(LinkedDevicesTags.LINK)).assertIsNotEnabled()
        compose.onNode(hasTestTag(LinkedDevicesTags.RETRY)).assertHeightIsAtLeast(44.dp).performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { actions.retries.get() == 1 }
        assertEquals("retries", 1, actions.retries.get())
    }
}
