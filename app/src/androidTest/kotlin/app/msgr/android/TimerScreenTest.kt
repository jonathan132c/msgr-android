package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.TimerActions
import app.msgr.android.ui.conversation.TimerMode
import app.msgr.android.ui.conversation.TimerScreen
import app.msgr.android.ui.conversation.TimerTags
import app.msgr.android.ui.conversation.TimerUiState
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The Timer screen (MSGR-5.2-ANDROID AC4) rendered from a seeded state, per the Timer artboard: the nine options, the
 * explanation card, 44dp+ rows, the selection and the bounded custom time. No DB, no network.
 */
@RunWith(AndroidJUnit4::class)
class TimerScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val picks = CopyOnWriteArrayList<Int>()
    private val backs = CopyOnWriteArrayList<Unit>()

    private val actions =
        object : TimerActions {
            override fun onBack() {
                backs += Unit
            }

            override fun onSelect(seconds: Int) {
                picks += seconds
            }
        }

    private val options =
        listOf("Off", "30 seconds", "5 minutes", "1 hour", "8 hours", "1 day", "1 week", "4 weeks", "Custom time")

    private val notes =
        listOf(
            "For you",
            "The countdown starts when you send.",
            "For them",
            "The countdown starts when they read it.",
            "Backups",
            "Timers under 1 day are never backed up.",
        )

    private fun show(
        seconds: Int? = 0,
        mode: TimerMode = TimerMode.Conversation,
    ) {
        compose.setContent { MsgrTheme { TimerScreen(TimerUiState(seconds, mode), actions) } }
    }

    @Test
    fun everyOptionAndTheExplanationExistAndEachOptionIsAtLeast44dp() {
        show()

        compose.onNode(heading("Disappearing messages")).assertExists()
        compose.onNode(hasContentDescription("Back to conversation")).assertHeightIsAtLeast(44.dp)
        compose
            .onNode(hasText("New messages in this chat are removed from every device after the time you pick. Everyone in the chat sees when the timer changes."))
            .assertExists()
        options.forEach { label ->
            compose.onNode(hasText(label) and isSelectable()).performScrollTo().assertHeightIsAtLeast(44.dp)
        }
        compose.onAllNodes(hasAnyAncestor(hasTestTag(TimerTags.OPTIONS)) and isSelectable()).assertCountEquals(9)
        notes.forEach { text -> compose.onNode(hasText(text)).performScrollTo().assertIsDisplayed() }
    }

    @Test
    fun theTimerInForceIsSelectedAndAPickIsReported() {
        show(seconds = 86_400)

        compose.onNode(hasText("1 day") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("1 week") and isSelectable()).assertIsNotSelected()
        compose.onNode(hasText("1 week") and isSelectable()).performScrollTo().performClick()
        compose.onNode(hasText("Off") and isSelectable()).performScrollTo().performClick()
        compose.onNode(hasContentDescription("Back to conversation")).performClick()
        compose.waitForIdle()

        assertEquals("picks", listOf(604_800, 0), picks.toList())
        assertEquals("backs", 1, backs.size)
    }

    @Test
    fun aTimerThatIsNoPresetShowsAsCustomTimeWithItsValue() {
        show(seconds = 259_200)

        compose.onNodeWithTag(TimerTags.CUSTOM).performScrollTo().assertIsSelected()
        compose.onNode(hasTestTag(TimerTags.CUSTOM) and hasText("3 days")).assertExists()
        options.dropLast(1).forEach { compose.onNode(hasText(it) and isSelectable()).assertIsNotSelected() }
    }

    @Test
    fun aCustomTimeIsBoundedTo4Weeks() {
        show()
        compose.onNodeWithTag(TimerTags.CUSTOM).performScrollTo().performClick()

        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).performTextReplacement("29")
        compose.onNodeWithTag(TimerTags.CUSTOM_SET).performClick()
        compose.onNode(hasText("Pick a time from 1 second to 4 weeks")).assertIsDisplayed()
        compose.waitForIdle()
        assertEquals("picks after 29 days", emptyList<Int>(), picks.toList())

        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).performTextReplacement("3")
        compose.onNodeWithTag(TimerTags.CUSTOM_SET).performClick()
        compose.waitForIdle()
        assertEquals("picks after 3 days", listOf(259_200), picks.toList())
    }

    /**
     * The conversation header's timer subtitle is the way in, as the Conversation artboard links it — and with no
     * timer it still shows, as "Disappearing messages off", so the screen can be reached to turn one on.
     */
    @Test
    fun theConversationHeadersTimerSubtitleIsAtLeast44dpOpensItAndReadsOffWithNoTimer() {
        val opened = CopyOnWriteArrayList<String>()
        val header =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit

                override fun onOpenTimer() {
                    opened += "timer"
                }

                override fun onOpenSafetyNumber() {
                    opened += "safety"
                }
            }
        val state = ConversationUiState(title = "Mara Okafor", selfAci = SERVED_ACI, timerSeconds = 0)
        compose.setContent {
            MsgrTheme { ConversationScreen(state, ComposerState(), header, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.onNodeWithText("Disappearing messages off").assertIsDisplayed()
        compose.onAllNodesWithText("Disappears after", substring = true).assertCountEquals(0)
        compose.onNodeWithTag(ConversationTags.OPEN_TIMER).assertHeightIsAtLeast(44.dp).performClick()
        compose.waitForIdle()

        assertEquals("header taps", listOf("timer"), opened.toList())
    }

    /** MSGR-11.26-ANDROID: while the stored timer loads, no option — not even Off — is drawn as selected or tappable. */
    @Test
    fun whileTheTimerLoadsNoOptionIsSelectedAndNoneIsEnabled() {
        compose.setContent { MsgrTheme { TimerScreen(TimerUiState(null, enabled = false), actions) } }

        val rows = compose.onAllNodes(hasAnyAncestor(hasTestTag(TimerTags.OPTIONS)) and isSelectable())
        rows.assertCountEquals(9)
        rows.assertAll(isNotSelected() and isNotEnabled())
        compose.onNode(hasTestTag(TimerTags.option(0)) and hasText("Off")).assertIsNotSelected()
    }

    /** MSGR-11.26-ANDROID: a disabled option row does not draw like an enabled one. */
    @Test
    fun aDisabledOptionRowLooksDifferentFromAnEnabledOne() {
        compose.setContent {
            MsgrTheme {
                Column {
                    Box(Modifier.weight(1f)) { TimerScreen(TimerUiState(86_400, enabled = true), actions) }
                    Box(Modifier.weight(1f)) { TimerScreen(TimerUiState(86_400, enabled = false), actions) }
                }
            }
        }

        val rows = compose.onAllNodesWithTag(TimerTags.option(0))
        val enabled = rows[0].assertIsEnabled().captureToImage().asAndroidBitmap()
        val disabled = rows[1].assertIsNotEnabled().captureToImage().asAndroidBitmap()
        assertFalse("the disabled Off row renders exactly like the enabled one", enabled.sameAs(disabled))
    }

    /** MSGR-11.26-ANDROID: a rejected custom time marks the field as in error and announces the message. */
    @Test
    fun anOutOfRangeCustomTimeIsTheFieldsAnnouncedError() {
        show()
        compose.onNodeWithTag(TimerTags.CUSTOM).performScrollTo().performClick()
        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).performTextReplacement("29")
        compose.onNodeWithTag(TimerTags.CUSTOM_SET).performClick()

        compose
            .onNodeWithTag(TimerTags.CUSTOM_AMOUNT)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Pick a time from 1 second to 4 weeks"))
        compose
            .onNodeWithTag(TimerTags.CUSTOM_ERROR, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).performTextReplacement("3")
        compose.onNodeWithTag(TimerTags.CUSTOM_AMOUNT).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    }

    @Test
    fun fromPrivacyItIsTheDefaultTimerScreen() {
        show(mode = TimerMode.Default)

        compose.onNode(heading("Default timer for new chats")).assertExists()
        compose.onNode(hasContentDescription("Back to privacy")).assertHeightIsAtLeast(44.dp)
        compose.onAllNodes(hasAnyAncestor(hasTestTag(TimerTags.OPTIONS)) and isSelectable()).assertCountEquals(9)
    }
}

/**
 * The Timer screen in the app over a real msgr.db on a registered device (MSGR-5.2-ANDROID AC4): reached from the
 * conversation header and from Privacy, a pick is stored and shows where it is used. Every step waits on its own node.
 */
@RunWith(AndroidJUnit4::class)
class TimerRouteTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    @Test
    fun picking1WeekAndGoingBackShowsDisappearsAfter1Week() {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 86_400))
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(chatRow("mara"))
            compose.onNode(chatRow("mara")).performClick()
            compose.awaitNode(hasText("Disappears after 1 day"))
            compose.onNodeWithTag(ConversationTags.OPEN_TIMER).performClick()

            compose.awaitNode(heading("Disappearing messages"))
            val week = hasTestTag(TimerTags.option(604_800))
            compose.awaitNode(week and isEnabled())
            compose.onNode(week).performScrollTo().performClick()
            compose.awaitNode(week and isSelected())
            compose.onNode(hasContentDescription("Back to conversation")).performClick()

            compose.awaitNode(hasText("Disappears after 1 week"))
            // The header (conversation row) and the "You set …" row (messages query) are separate flows; the header
            // landing first says nothing about the list, so wait on the system row's own node before scrolling to it.
            compose.awaitNode(hasText("You set disappearing messages to 1 week"))
            compose.onNodeWithTag(ConversationTags.LIST).performScrollToNode(hasText("You set disappearing messages to 1 week"))
            compose.onNode(hasText("You set disappearing messages to 1 week")).assertIsDisplayed()
            val stored = storedConversations().single { it.id == "mara" }.expireTimerSeconds
            assertEquals("stored timer", 604_800, stored)
        }
    }

    @Test
    fun theDefaultTimerRowSetsTheTimerNewChatsStartWith() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.openPrivacy()
            compose.tapPrivacyRow(PrivacyTags.DEFAULT_TIMER)

            compose.awaitNode(heading("Default timer for new chats"))
            val week = hasTestTag(TimerTags.option(604_800))
            compose.awaitNode(week and isEnabled())
            compose.onNode(week).performScrollTo().performClick()
            compose.awaitNode(week and isSelected())
            compose.onNode(hasContentDescription("Back to privacy")).performClick()

            compose.awaitNode(hasTestTag(PrivacyTags.DEFAULT_TIMER) and hasText("1 week"))
            val created = runBlocking { conversationDao().createOrOpenDirect(NEW_PEER) }
            val timer = storedConversations().single { it.id == created }.expireTimerSeconds
            assertEquals("a new chat's timer", 604_800, timer)
        }
    }

    private companion object {
        const val NEW_PEER = "00000000-0000-4000-8000-0000000000c7"
    }
}
