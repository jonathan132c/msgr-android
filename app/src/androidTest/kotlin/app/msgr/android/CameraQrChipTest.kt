package app.msgr.android

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraQrLookups
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.devices.LinkedDevicesTags
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.13-ANDROID AC1: fixture QR frames of a desktop link code, a username link, a group invite and a safety number
 * fed to the camera's analyzer (FakeCameraSession.showQr, decoded by the production QrFrameDecoder) each show their chip
 * within 1 s of the frame — measured, the actual ms in the message — as a polite live region named "QR code found:
 * <label>", 44dp tall, centred, above the zoom pills; a tap opens the confirm sheet (nothing linked), the contact profile
 * with Message, the group preview with Join (nothing joined), and the safety-number result. Each clause is its own
 * assertion, and every wait is on the node it expects.
 */
@RunWith(AndroidJUnit4::class)
class CameraQrChipTest {
    private val camera = FakeCameraRule()
    private val lookups = CameraQrLookupsRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(camera)
            .around(lookups)
            .around(compose)

    /** Opens the camera, shows [code], and checks the chip [label] appeared within 1 s, announced and placed. */
    private fun chipFor(
        code: String,
        label: String,
    ) {
        compose.openCameraFromChatList()
        compose.awaitNode(described("Take photo"))
        compose.awaitNode(described("Zoom 1×"))
        val frameAt = camera.session.showQr(code)

        val elapsed = compose.awaitNodeSince(qrChip(label), frameAt)

        assertTrue("'$label' chip after $elapsed ms (budget $CHIP_BUDGET_MS)", elapsed < CHIP_BUDGET_MS)
        compose.onNode(qrChip(label) and hasContentDescription("QR code found: $label")).assertExists()
        compose.onNode(qrChip(label) and politeLiveRegion).assertExists()
        assertPlacedAbovePills()
    }

    /** 44dp tall, centred on the viewfinder within 1dp, its bottom above the zoom pills' top. */
    private fun assertPlacedAbovePills() {
        val chip = compose.onNodeWithTag(CameraTags.QR_CHIP).getUnclippedBoundsInRoot()
        val viewfinder = compose.onNodeWithTag(CameraTags.VIEWFINDER).getUnclippedBoundsInRoot()
        val pill = compose.onNode(described("Zoom 1×")).getUnclippedBoundsInRoot()
        val height = chip.bottom - chip.top
        assertEquals("chip height ${height.value}dp", 44f, height.value, 0.5f)
        val chipCentre = (chip.left + chip.right) / 2
        val viewfinderCentre = (viewfinder.left + viewfinder.right) / 2
        val offCentre = abs((chipCentre - viewfinderCentre).value)
        assertTrue("chip centre $chipCentre vs viewfinder $viewfinderCentre", offCentre <= 1f)
        assertTrue("chip bottom ${chip.bottom} is not above the pills' top ${pill.top}", chip.bottom <= pill.top + 0.5.dp)
    }

    @Test
    fun desktopLinkChipOpensTheConfirmSheetAndLinksNothing() {
        chipFor(QrFixtures.desktopLink(), "Link this desktop")

        compose.onNode(qrChip("Link this desktop")).performClick()

        compose.awaitNode(hasTestTag(LinkedDevicesTags.CONFIRM_ROOT))
        compose.onNode(hasTestTag(LinkedDevicesTags.DEVICE_NAME) and hasText("New device")).assertExists()
        compose.onNode(hasText("will see every message", substring = true)).assertExists()
        compose.onNode(hasText("Link this device")).assertExists()
        assertEquals("links before confirm", emptyList<String>(), lookups.calls.filter { it.startsWith("link") })
        assertFalse("the camera still reads codes under the sheet", camera.session.readingQr)
    }

    @Test
    fun usernameChipReadsAddMaraOkaforAndOpensHerProfileWithMessage() {
        seedConversations(ConversationFixture.conversation())
        chipFor(QrFixtures.usernameLink, "Add ${QrFixtures.CONTACT}")

        compose.onNode(qrChip("Add ${QrFixtures.CONTACT}")).performClick()

        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
        compose.awaitNode(hasTestTag(ContactProfileTags.MESSAGE))
        assertEquals("lookups", listOf("contactName mara.42", "openUsername mara.42"), lookups.calls.toList())
    }

    @Test
    fun groupInviteChipReadsJoinGroupAndOpensThePreviewWithJoin() {
        // Production's group-name seam (no stub): an invite carries only a link id, so the chip is "Join group".
        chipFor(QrFixtures.groupInvite, "Join group")

        compose.onNode(qrChip("Join group")).performClick()

        compose.awaitNode(hasTestTag(CameraTags.QR_GROUP_NAME) and hasText("Group invite"))
        compose.onNode(hasTestTag(CameraTags.QR_GROUP_JOIN) and hasText("Join")).assertExists()
        assertEquals("joins before Join", emptyList<String>(), lookups.calls.filter { it.startsWith("joinGroup") })
    }

    @Test
    fun safetyNumberChipRunsTheComparisonAndShowsTheResult() {
        chipFor(QrFixtures.safetyNumber(), "Verify safety number")

        compose.onNode(qrChip("Verify safety number")).performClick()

        compose.awaitNode(
            hasTestTag(CameraTags.QR_SAFETY_RESULT) and hasText("Safety number matches ${QrFixtures.CONTACT}"),
        )
        assertEquals("comparisons", listOf("matchSafetyNumber"), lookups.calls.toList())
    }

    // MSGR-11.222-ANDROID: while a tapped username is looked up, the chip is announced as the lookup itself, never as
    // "QR code found: Looking up …"; once the relay answers, the found chip's announcement is back.
    @Test
    fun aUsernameLookupIsAnnouncedAsLookingUpNotAsAFoundCode() {
        val answer = CompletableDeferred<String?>()
        CameraQrLookups.openUsername = { _, _ -> answer.await() }
        val added = "Add ${QrFixtures.CONTACT}"
        val looking = "Looking up ${QrFixtures.CONTACT}…"
        chipFor(QrFixtures.usernameLink, added)

        compose.onNode(qrChip(added)).performClick()

        compose.awaitNode(qrChip(looking))
        compose.onNode(qrChip(looking) and hasContentDescription(looking) and politeLiveRegion).assertExists()
        compose.onNode(hasContentDescription("QR code found:", substring = true)).assertDoesNotExist()
        answer.complete(null)
        compose.awaitNode(qrChip(added) and hasContentDescription("QR code found: $added") and politeLiveRegion)
    }

    private companion object {
        const val CHIP_BUDGET_MS = 1_000L
    }
}
