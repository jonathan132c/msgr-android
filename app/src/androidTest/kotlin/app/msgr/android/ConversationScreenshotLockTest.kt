package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.ScreenshotLock
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-33.9-ANDROID AC4 (stateless half): a chat locked on this phone draws its header and the lock card — "Screenshots
 * are allowed on this phone", who only shares it with devices that block screenshots, "Turn on Block screenshots" — and
 * NO message text node and no composer, even when rows are handed to the screen. Presence is asserted apart from the
 * measured layout: the card centred horizontally, wholly below the header, its button at least 44dp. The button's tap
 * is the one event; once the state unlocks, the messages and composer are there and the card is gone.
 */
@RunWith(AndroidJUnit4::class)
class ConversationScreenshotLockTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = CopyOnWriteArrayList<String>()
    private var lock by mutableStateOf<ScreenshotLock?>(ScreenshotLock.Direct)
    private var title by mutableStateOf("Mara")

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit

            override fun onTurnOnBlockScreenshots() {
                events += "turn-on"
            }
        }

    private val rows =
        BODIES.mapIndexed { i, body ->
            MessageRow(
                id = "m$i",
                conversationId = "c1",
                senderAci = if (i % 2 == 0) PEER else SELF,
                sentAt = T0 + i,
                body = body,
                status = MessageStatus.Delivered,
            )
        }

    private fun show() {
        compose.setContent {
            MsgrTheme {
                ConversationScreen(
                    state = ConversationUiState(title = title, selfAci = SELF, messages = rows, screenshotLock = lock),
                    composer = ComposerState(),
                    actions = actions,
                    format = ConversationFormat(),
                )
            }
        }
    }

    @Test
    fun theLockCardShowsAndNoMessageTextNodeOrComposerExists() {
        show()

        compose.onNodeWithText("Screenshots are allowed on this phone").assertIsDisplayed()
        compose.onNodeWithText("Mara only shares this chat with devices that block screenshots.").assertIsDisplayed()
        compose.onNodeWithText("Turn on Block screenshots").assertIsDisplayed()
        compose.onNodeWithText("Mara").assertIsDisplayed()
        BODIES.forEach { body ->
            val nodes = compose.onAllNodesWithText(body, substring = true, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals("nodes holding '$body' while locked", 0, nodes.size)
        }
        compose.onAllNodes(hasTestTag(ConversationTags.COMPOSER_FIELD)).assertCountEquals(0)
    }

    @Test
    fun theCardIsCentredBelowTheHeaderAndItsButtonIsAtLeast44dp() {
        show()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val card = compose.onNodeWithTag(ConversationTags.SCREENSHOT_LOCK_CARD).getUnclippedBoundsInRoot()
        val header = compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).getUnclippedBoundsInRoot()

        val cardCentre = (card.left + card.right) / 2
        val rootCentre = (root.left + root.right) / 2
        val offCentre = abs((cardCentre - rootCentre).value)
        assertTrue("card centre $cardCentre vs root centre $rootCentre", offCentre <= 1f)
        assertTrue("card top ${card.top} is not below the header's bottom ${header.bottom}", card.top >= header.bottom)
        compose.onNodeWithTag(ConversationTags.SCREENSHOT_LOCK_BUTTON).assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun aGroupLockNamesTheAdmins() {
        lock = ScreenshotLock.Group
        title = "Tenants Union"
        show()

        val sentence = "This group's admins only share it with devices that block screenshots."
        compose.onNodeWithText(sentence).assertIsDisplayed()
        compose.onAllNodes(hasText("Tenants Union only shares", substring = true)).assertCountEquals(0)
    }

    @Test
    fun theButtonReportsOneEventAndUnlockingShowsTheMessagesAndComposerAndDropsTheCard() {
        show()

        compose.onNodeWithTag(ConversationTags.SCREENSHOT_LOCK_BUTTON).performClick()
        compose.waitForIdle()
        assertEquals("events", listOf("turn-on"), events.toList())

        compose.runOnIdle { lock = null }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodesWithText(BODIES.first()).fetchSemanticsNodes().isNotEmpty() }
        BODIES.forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertExists()
        compose.onAllNodes(hasTestTag(ConversationTags.SCREENSHOT_LOCK_CARD)).assertCountEquals(0)
    }

    @Test
    fun aChatStillWaitingToLearnWhetherItIsLockedShowsNothingButTheHeader() {
        lock = ScreenshotLock.Pending
        show()

        BODIES.forEach { body ->
            assertEquals(0, compose.onAllNodesWithText(body, substring = true).fetchSemanticsNodes().size)
        }
        compose.onAllNodes(hasTestTag(ConversationTags.COMPOSER_FIELD)).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(ConversationTags.SCREENSHOT_LOCK_CARD)).assertCountEquals(0)
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val T0 = 1_700_000_000_000L
        const val TIMEOUT_MS = 5_000L
        val BODIES = listOf("meet at nine", "bring the minutes", "see you there")
    }
}
