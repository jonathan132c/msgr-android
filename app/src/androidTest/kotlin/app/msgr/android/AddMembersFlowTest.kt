package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.AddMembersFixture.JONAS
import app.msgr.android.AddMembersFixture.MARA
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.SendFailure
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * Add members' confirm flow (MSGR-6.4-ANDROID AC6/AC7) through [app.msgr.android.ui.group.AddMembersContent]: the
 * sheet names the people and the group, "Add to group" calls the add seam exactly once with both acis and their short
 * names, and the reply maps to the done state, "Only admins can add members now" (selection kept) or a failure with
 * Retry (selection kept). The relay side of the same add — one PATCH, the group key to every new device, one row — is
 * :core's GroupAddMembersFlowTest over FakeGroupServer; here the transcript row it writes renders as "You added Mara
 * and Jonas". Every wait is on the node it waits for, bounded.
 */
@RunWith(AndroidJUnit4::class)
class AddMembersFlowTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = AddMembersFixture.Calls()

    private fun selectMaraAndJonasAndConfirm() {
        compose.onNodeWithTag(AddMembersTags.row(MARA)).performClick()
        compose.onNodeWithTag(AddMembersTags.row(JONAS)).performClick()
        compose.onNodeWithTag(AddMembersTags.ADD).performClick()
        compose.onNodeWithTag(AddMembersTags.SHEET).assertExists()
        compose.onNodeWithTag(AddMembersTags.CONFIRM).performClick()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun confirmingAddsBothInOneCallAndShowsTheDoneState() {
        compose.setContent { MsgrTheme { AddMembersFixture.Content(calls, roster = { AddMembersFixture.groupWithBoth }) } }
        compose.onNodeWithTag(AddMembersTags.row(MARA)).performClick()
        compose.onNodeWithTag(AddMembersTags.row(JONAS)).performClick()
        compose.onNodeWithTag(AddMembersTags.ADD).performClick()

        compose.onNode(hasText("Add Mara and Jonas to Tenants Union?")).assertExists()
        compose.onNode(hasText("Everyone in the group will see that you added them.")).assertExists()
        compose.onNodeWithTag(AddMembersTags.CANCEL).assertExists()
        compose.onNodeWithTag(AddMembersTags.CONFIRM).performClick()
        awaitTag(AddMembersTags.DONE)

        assertEquals("add calls", 1, calls.adds.size)
        assertEquals("acis", listOf(MARA, JONAS), calls.adds.single().first)
        assertEquals("names", mapOf(MARA to "Mara", JONAS to "Jonas"), calls.adds.single().second)
        compose.onNode(hasText("2 people added")).assertExists()
        compose.onNode(hasText("The group now shows \"You added Mara and Jonas\".")).assertExists()
        compose.onNodeWithTag(AddMembersTags.BACK_TO_GROUP).performClick()
        compose.waitForIdle()
        assertEquals("Back to group", 1, calls.backToGroup.size)
    }

    @Test
    fun cancelClosesTheSheetWithoutAnyCall() {
        compose.setContent { MsgrTheme { AddMembersFixture.Content(calls) } }
        compose.onNodeWithTag(AddMembersTags.row(MARA)).performClick()
        compose.onNodeWithTag(AddMembersTags.ADD).performClick()

        compose.onNodeWithTag(AddMembersTags.CANCEL).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(AddMembersTags.SHEET).assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Mara").assertExists()
        assertEquals("add calls", 0, calls.adds.size)
    }

    @Test
    fun a403ShowsOnlyAdminsCanAddMembersNowAndKeepsTheSelection() {
        compose.setContent {
            MsgrTheme { AddMembersFixture.Content(calls, outcomes = listOf(GroupFailure.NotAllowed)) }
        }

        selectMaraAndJonasAndConfirm()
        awaitTag(AddMembersTags.PROBLEM)

        compose.onNode(hasText("Only admins can add members now")).assertExists()
        compose.onNodeWithTag(AddMembersTags.RETRY).assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Mara").assertExists()
        compose.onNodeWithContentDescription("Remove Jonas").assertExists()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Add 2 people")).assertIsEnabled()
        compose.onNodeWithTag(AddMembersTags.DONE).assertDoesNotExist()
        assertEquals("add calls", 1, calls.adds.size)
    }

    @Test
    fun aNetworkFailureKeepsTheSelectionAndRetryAddsThemThen() {
        val outcomes = listOf(GroupFailure.NetworkUnavailable, GroupOutcome.Patched(13))
        compose.setContent {
            MsgrTheme {
                AddMembersFixture.Content(
                    calls,
                    outcomes = outcomes,
                    roster = { attempt -> if (attempt < 2) AddMembersFixture.group else AddMembersFixture.groupWithBoth },
                )
            }
        }

        selectMaraAndJonasAndConfirm()
        awaitTag(AddMembersTags.RETRY)

        compose.onNode(hasText("They were not added. Check your connection and try again.")).assertExists()
        compose.onNodeWithContentDescription("Remove Mara").assertExists()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Add 2 people")).assertIsEnabled()
        compose.onNodeWithTag(AddMembersTags.RETRY).performClick()
        awaitTag(AddMembersTags.DONE)

        assertEquals("add calls", 2, calls.adds.size)
        assertEquals("the retry's acis", listOf(MARA, JONAS), calls.adds.last().first)
    }

    @Test
    fun aKeyShareThatFailedAfterThePatchStillEndsInTheDoneState() {
        val undelivered = GroupFailure.Undelivered(SendFailure.NetworkUnavailable)
        compose.setContent {
            MsgrTheme {
                AddMembersFixture.Content(
                    calls,
                    outcomes = listOf(undelivered),
                    roster = { AddMembersFixture.groupWithBoth },
                )
            }
        }

        selectMaraAndJonasAndConfirm()
        awaitTag(AddMembersTags.DONE)

        compose.onNode(hasText("2 people added")).assertExists()
        assertEquals("add calls", 1, calls.adds.size)
    }

    @Test
    fun addMorePeopleStartsAgainWithNoSelection() {
        compose.setContent { MsgrTheme { AddMembersFixture.Content(calls, roster = { AddMembersFixture.groupWithBoth }) } }
        selectMaraAndJonasAndConfirm()
        awaitTag(AddMembersTags.DONE)

        compose.onNodeWithTag(AddMembersTags.ADD_MORE).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(AddMembersTags.DONE).assertDoesNotExist()
        compose.onNodeWithTag(AddMembersTags.CHIPS).assertDoesNotExist()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Select people to add")).assertExists()
    }

    @Test
    fun theTranscriptShowsYouAddedMaraAndJonas() {
        val row =
            MessageRow(
                id = "added",
                conversationId = GroupFixture.GROUP_ID,
                senderAci = GroupFixture.SELF,
                sentAt = AddMembersFixture.NOW,
                body = AddMembersRules.namesBody(listOf("Mara", "Jonas")),
                kind = MessageKind.MembersAdded,
            )
        val state = ConversationUiState(title = "Tenants Union", selfAci = GroupFixture.SELF, messages = listOf(row))
        val actions =
            object : ConversationActions {
                override fun onBack() = Unit

                override fun onComposerChange(text: String) = Unit

                override fun onSend() = Unit

                override fun onReply(message: MessageRow) = Unit

                override fun onCancelReply() = Unit

                override fun onRetry(message: MessageRow) = Unit
            }

        compose.setContent {
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.onNode(hasText("You added Mara and Jonas")).assertExists()
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
