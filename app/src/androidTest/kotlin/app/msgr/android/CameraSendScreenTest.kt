package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraReviewScreen
import app.msgr.android.ui.camera.CameraSendState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.ReviewPhoto
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.AddCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-31.19-ANDROID AC1 and AC7 over the stateless review screen (the Compose half): the Send button's two states and
 * its label, the top row's Retake and edit-toolbar slot, the sheet's note, local search, checkbox rows, and the sheet text
 * scaling with the font setting as a MEASURED layout change. The route's own behaviour (discard question, send, the
 * capture directory) is CameraDiscardTest's. The font scale is a [LocalDensity] override: no system setting changes.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows =
        listOf(
            ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 3),
            ConversationRow("union", ConversationKind.Group, title = "Tenants Union", lastMessageAt = 2),
            ConversationRow("dad", peerAci = "aci-dad", title = "Dad", lastMessageAt = 1),
        )
    private val targets =
        SendSheetRules.targets(
            rows,
            listOf(AddCandidate("aci-mark", "Mark Lee", "marklee")),
            "aci-self",
            groupSizes = mapOf("union" to UNION_MEMBERS),
        )
    private val state = CameraSendState()
    private val sends = mutableListOf<Pair<CaptureSendPlan, String?>>()
    private var retakes = 0

    private fun show(fontScale: () -> Float = { 1f }) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale())) {
                MsgrTheme {
                    CameraReviewScreen(
                        photo = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE)),
                        targets = targets,
                        state = state,
                        onRetake = { retakes++ },
                        onSend = { plan, caption -> sends += plan to caption },
                    )
                }
            }
        }
    }

    /**
     * Row [key], scrolled into the sheet's list first when the list holds it (a lazy list composes only what is in
     * view); a row the search hides is left for the caller to assert gone.
     */
    private fun row(key: String): SemanticsNodeInteraction {
        val tag = hasTestTag(CameraTags.sendRow(key))
        if (key in state.visible(targets).map { it.key }) {
            compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(tag)
        }
        return compose.onNode(tag)
    }

    @Test
    fun sendIsDisabledAndAsksWhoWithNobodyAndReadsSendToTwoOnceTwoChatsAreChecked() {
        show()
        val send = compose.onNodeWithTag(CameraTags.SEND_BUTTON)

        send.assertIsNotEnabled().assertTextContains("Choose who to send to")
        send.performClick()
        assertEquals("sends with nobody picked", 0, sends.size)

        row("chat:mara").performClick()
        row("chat:dad").performClick()

        send.assertIsEnabled().assertTextContains("Send to 2")
        send.performClick()
        assertEquals("sends after one tap", 1, sends.size)
        assertEquals("the plan's chats", listOf("mara", "dad"), sends.single().first.chats.map { it.id })
        assertEquals("no caption typed", null, sends.single().second)
    }

    @Test
    fun theCaptionTypedInTheMessageFieldTravelsWithTheSend() {
        show()
        compose.onNodeWithTag(CameraTags.MESSAGE_FIELD).performTextInput("  Lunch at Rosa’s  ")
        row("chat:dad").performClick()

        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        assertEquals("the caption sent", "Lunch at Rosa’s", sends.single().second)
    }

    @Test
    fun theTopRowHoldsRetakeAtTheStartAndTheEditToolbarSlotAtTheEndInsideTheTwelveDpInset() {
        show()
        val root = compose.onNodeWithTag(CameraTags.REVIEW).getBoundsInRoot()
        val retake = compose.onNode(hasContentDescription("Retake"))

        retake.assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp)
        assertNear("Retake's start edge", 12.dp.value, retake.getBoundsInRoot().left.value)
        val toolbar = compose.onNodeWithTag(CameraTags.EDIT_TOOLBAR)
        compose.onNode(hasContentDescription("Edit")).assertExists()
        assertNear("the toolbar's end edge", (root.right - 12.dp).value, toolbar.getBoundsInRoot().right.value)
        retake.performClick()
        assertEquals("retakes", 1, retakes)
    }

    @Test
    fun theSheetNoteReadsLocationDataIsRemoved() {
        show()

        compose.onNodeWithTag(CameraTags.SEND_NOTE).assertTextContains("Location data is removed")
        compose.onNodeWithTag(CameraTags.SEND_TITLE).assertTextContains("Send to")
    }

    @Test
    fun theSearchFiltersChatsAndContactsLocallyAndOnlyContactsWhileTyping() {
        show()
        row("chat:mara").assertExists()
        row("contact:aci-mark").assertDoesNotExist()

        compose.onNodeWithTag(CameraTags.SEND_SEARCH).performTextInput("Ma")

        row("chat:mara").assertExists()
        row("contact:aci-mark").assertExists()
        row("chat:dad").assertDoesNotExist()
        row("chat:union").assertDoesNotExist()
        row("story").assertExists()
    }

    @Test
    fun aPickSurvivesASearchThatHidesItsRow() {
        show()
        row("chat:dad").performClick()

        compose.onNodeWithTag(CameraTags.SEND_SEARCH).performTextInput("Ma")

        row("chat:dad").assertDoesNotExist()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextContains("Send to 1")
    }

    @Test
    fun eachRecipientRowIsACheckboxWithItsNameAndSecondLine() {
        show()
        val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

        listOf("story" to "My story", "chat:mara" to "Mara Okafor", "chat:union" to "Tenants Union", "chat:dad" to "Dad")
            .forEach { (key, name) ->
                row(key).assert(checkbox).assertTextContains(name).assertIsOff()
            }
        row("story").assertTextContains("Visible for 24 hours")
        // The artboard's group line: "Group · N members" from the roster, not a bare "Group".
        row("chat:union").assertTextContains("Group · $UNION_MEMBERS members")
        row("chat:mara").assertTextContains("Chat")
        row("chat:mara").performClick()
        row("chat:mara").assertIsOn()
    }

    @Test
    fun theSheetTextGrowsWithTheFontSizeWhileTheSheetStaysAt330dpWithSendInIt() {
        var scale by mutableFloatStateOf(1f)
        show { scale }
        val titleBefore = compose.onNodeWithTag(CameraTags.SEND_TITLE).getBoundsInRoot()
        val nameBefore = compose.onNode(hasText("Mara Okafor"), useUnmergedTree = true).getBoundsInRoot()
        compose.onNodeWithTag(CameraTags.SEND_SHEET).assertHeightIsEqualTo(CameraSendDimens.sheetHeight)

        scale = LARGE_SCALE
        compose.waitForIdle()

        val titleAfter = compose.onNodeWithTag(CameraTags.SEND_TITLE).getBoundsInRoot()
        val nameAfter = compose.onNode(hasText("Mara Okafor"), useUnmergedTree = true).getBoundsInRoot()
        val titleGrowth = (titleAfter.bottom - titleAfter.top).value / (titleBefore.bottom - titleBefore.top).value
        val nameGrowth = (nameAfter.bottom - nameAfter.top).value / (nameBefore.bottom - nameBefore.top).value
        assertTrue("the title grew $titleGrowth x at font scale $LARGE_SCALE", titleGrowth >= MIN_GROWTH)
        assertTrue("a row name grew $nameGrowth x at font scale $LARGE_SCALE", nameGrowth >= MIN_GROWTH)
        compose.onNodeWithTag(CameraTags.SEND_SHEET).assertHeightIsEqualTo(CameraSendDimens.sheetHeight)
        val sheet = compose.onNodeWithTag(CameraTags.SEND_SHEET).getBoundsInRoot()
        val send = compose.onNodeWithTag(CameraTags.SEND_BUTTON).getBoundsInRoot()
        assertTrue("Send $send is outside the sheet $sheet", send.top >= sheet.top && send.bottom <= sheet.bottom)
    }

    /** The sheet before its rows are read: [storyOn] is the Stories switch, [failed] a msgr.db/runtime open failure. */
    private fun showLoading(
        storyOn: Boolean,
        failed: Boolean = false,
        onRetry: () -> Unit = {},
    ) {
        compose.setContent {
            MsgrTheme {
                CameraReviewScreen(
                    photo = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE)),
                    targets = null,
                    state = state,
                    onRetake = {},
                    onSend = { plan, caption -> sends += plan to caption },
                    storyWhileLoading = storyOn,
                    loadFailed = failed,
                    onRetryLoad = onRetry,
                )
            }
        }
    }

    @Test
    fun whileTheChatsLoadMyStoryIsOfferedOnlyWhenTheStoriesSwitchReadOn() {
        var on by mutableStateOf(false)
        compose.setContent {
            MsgrTheme {
                CameraReviewScreen(
                    photo = ReviewPhoto.Shown(ImageBitmap(PHOTO_EDGE, PHOTO_EDGE)),
                    targets = null,
                    state = state,
                    onRetake = {},
                    onSend = { _, _ -> },
                    storyWhileLoading = on,
                )
            }
        }
        compose.onNodeWithTag(CameraTags.SEND_LOADING).assertExists()
        compose.onNodeWithTag(CameraTags.sendRow("story")).assertDoesNotExist()

        on = true
        compose.waitForIdle()

        compose.onNodeWithTag(CameraTags.sendRow("story")).assertExists()
    }

    @Test
    fun aFailedLoadShowsItsFailureAndTryAgainInsteadOfLoadingForGood() {
        var retries = 0
        showLoading(storyOn = false, failed = true, onRetry = { retries++ })

        compose.onNodeWithTag(CameraTags.SEND_LOADING).assertDoesNotExist()
        compose.onNodeWithTag(CameraTags.SEND_LOAD_FAILED).assertTextContains("Could not load your chats")
        val retry = compose.onNodeWithTag(CameraTags.SEND_LOAD_RETRY)
        retry.assertTextContains("Try again")
        assertTrue("Try again is under 44dp", retry.getBoundsInRoot().let { it.bottom - it.top } >= 44.dp)
        retry.performClick()
        assertEquals("retries", 1, retries)
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsNotEnabled()
    }

    private fun assertNear(
        what: String,
        expected: Float,
        actual: Float,
    ) = assertTrue("$what: expected $expected dp, was $actual dp", abs(expected - actual) <= TOLERANCE)

    private companion object {
        const val PHOTO_EDGE = 4
        const val LARGE_SCALE = 2f
        const val MIN_GROWTH = 1.6f
        const val TOLERANCE = 1f
        const val UNION_MEMBERS = 5
    }
}
