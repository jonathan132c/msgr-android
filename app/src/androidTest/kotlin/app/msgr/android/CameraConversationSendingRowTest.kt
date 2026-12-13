package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-31.21-ANDROID AC2's last clause over the stateless conversation screen: the photo a conversation camera's Send
 * stored (an outgoing [MessageKind.Attachment] row with its caption) shows in the conversation with the meta line
 * "HH:mm · Sending" while it is on its way, and the same row reads "· Sent" once its status moves on. The route's
 * real send, with the relay holding the PUT, is CameraConversationSendFlowTest's.
 */
@RunWith(AndroidJUnit4::class)
class CameraConversationSendingRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private var status by mutableStateOf(MessageStatus.Sending)

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    private fun photo(status: MessageStatus): MessageRow = MessageRow(
        id = PHOTO_ID,
        conversationId = "mara",
        senderAci = self,
        sentAt = ConversationFixture.at(14, 30),
        status = status,
        kind = MessageKind.Attachment,
        body = CAPTION,
        attachments = listOf(StoredAttachment(0, attachmentPointer(PHOTO_ID), AttachmentState.Ready)),
    )

    /** The photo's row showing the outgoing meta line "14:30 · [label]" (the fixture's time, formatted in UTC). */
    private fun photoRow(label: String): SemanticsMatcher = hasTestTag(ConversationTags.message(PHOTO_ID)) and
        hasAnyDescendant(hasTextMatching(Regex("""\d\d:\d\d · $label""")))

    @Test
    fun theSentPhotoShowsSendingInTheConversationThenSent() {
        compose.setContent {
            val state =
                ConversationUiState(
                    title = "Mara Okafor",
                    selfAci = self,
                    messages = ConversationFixture.messages("mara", self) + photo(status),
                )
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }

        compose.awaitNode(photoRow("Sending"))

        status = MessageStatus.Sent
        compose.awaitNode(photoRow("Sent"))
        compose.onAllNodes(photoRow("Sending")).assertCountEquals(0)
    }

    private companion object {
        const val PHOTO_ID = "camera-photo"
        const val CAPTION = "Lunch at Rosa’s"
    }
}
