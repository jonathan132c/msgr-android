package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.VoicePlayback
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.VoiceSpeed
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-11.22-ANDROID: the voice controls work with TalkBack. The speed label's description keeps the note's length, a
 * note that cannot play says why, and "Record voice message" — a hold gesture for touch — has a click action that
 * records and sends through the same callbacks.
 */
@RunWith(AndroidJUnit4::class)
class VoiceAccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val events = mutableListOf<String>()

    private fun voice(
        id: String,
        state: AttachmentState,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(14, 4),
        body = "42000",
        status = MessageStatus.Read,
        kind = MessageKind.Voice,
        attachments = listOf(StoredAttachment(0, voicePointer(id), state)),
    )

    private fun voicePointer(id: String) = AttachmentPointer(
        attachmentId = "att-$id",
        key = ByteArray(32),
        nonce = ByteArray(12),
        digest = ByteArray(32),
        size = 1_000,
        contentType = AttachmentPointer.VOICE_CONTENT_TYPE,
        durationMs = 42_000,
    )

    /** The screen over [messages], recording every voice callback into [events] and holding composer state. */
    private fun show(messages: List<MessageRow>) {
        compose.setContent {
            var composer by remember { mutableStateOf(ComposerState()) }
            var speed by remember { mutableStateOf(VoiceSpeed.Normal) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onCycleSpeed() {
                        speed = speed.next()
                    }

                    override fun onVoiceStart() {
                        events += "start"
                        composer = composer.copy(recording = true)
                    }

                    override fun onVoiceRelease() {
                        events += "release"
                        composer = composer.copy(recording = false)
                    }

                    override fun onVoiceCancel() {
                        events += "cancel"
                        composer = composer.copy(recording = false)
                    }
                }
            val state =
                ConversationUiState(
                    title = "Mara Okafor",
                    selfAci = self,
                    messages = messages,
                    voice = VoicePlayback(speed = speed),
                )
            MsgrTheme { ConversationScreen(state, composer, actions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }

    @Test
    fun theSpeedLabelsDescriptionKeepsTheNotesDuration() {
        show(listOf(voice("ready", AttachmentState.Ready)))

        compose.onNodeWithContentDescription("0:42, Playback speed 1x").assertExists()
        compose.onNodeWithText("0:42 · 1x").performClick()
        compose.awaitNode(hasContentDescription("0:42, Playback speed 1.5x"))
    }

    @Test
    fun aPendingOrFailedVoiceNoteSaysWhyItCannotPlay() {
        show(listOf(voice("pending", AttachmentState.Pending), voice("failed", AttachmentState.Failed)))

        compose.onNode(hasStateDescription("Downloading")).assertIsNotEnabled()
        compose.onNode(hasStateDescription("Couldn't load")).assertIsNotEnabled()
    }

    @Test
    fun aReadyVoiceNoteHasNoWaitingState() {
        show(listOf(voice("ready", AttachmentState.Ready)))

        compose.onNode(hasStateDescription("Downloading")).assertDoesNotExist()
        compose.onNode(hasStateDescription("Couldn't load")).assertDoesNotExist()
    }

    @Test
    fun theRecordButtonsClickActionRecordsThenSends() {
        show(emptyList())
        val record = compose.onNodeWithContentDescription("Record voice message")

        record.assert(hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitNode(hasText("Recording · release to send"))
        compose.onNode(hasContentDescription("Record voice message") and hasStateDescription("Recording")).assertExists()
        record.performSemanticsAction(SemanticsActions.OnClick)

        compose.awaitNode(hasContentDescription("Record voice message") and !hasStateDescription("Recording"))
        assertEquals("voice events for two activations", listOf("start", "release"), events)
    }

    @Test
    fun theDiscardActionCancelsARecording() {
        show(emptyList())
        val record = compose.onNodeWithContentDescription("Record voice message")

        record.performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitNode(hasText("Recording · release to send"))
        val discard =
            record.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Discard recording" }
        compose.runOnIdle { discard.action() }

        compose.awaitNode(hasContentDescription("Record voice message") and !hasStateDescription("Recording"))
        assertEquals("voice events for start then discard", listOf("start", "cancel"), events)
    }
}
