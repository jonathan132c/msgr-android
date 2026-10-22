package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/**
 * The composer row from the Conversation artboard: "Add attachment" (MSGR-5.4-ANDROID: opens the Photos & videos /
 * File menu), the "Message" field, and a trailing 44dp control — the "Record voice message" mic while the field is
 * empty (hold to record, release to send, drag off to discard), "Send" once it has text. A reply chip sits above the
 * row while a message is being quoted, the attachment menu while it is open, and a picked photo's preview sheet.
 * While this account's own message is being edited (MSGR-5.6-ANDROID) an "Editing message" chip sits above the row
 * and Send saves the edit. When the draft holds an https link and Privacy's "Link previews" is on (MSGR-5.12-ANDROID)
 * the [LinkPreviewChip] offers "Generate preview" above the row; Send never waits for it.
 */
@Composable
internal fun Composer(
    composer: ComposerState,
    state: ConversationUiState,
    actions: ConversationActions,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (composer.editing != null) EditingChip(actions)
        composer.replyTo?.let { ReplyChip(it.body.orEmpty(), it.senderAci == state.selfAci, state.title, actions) }
        // MSGR-5.12-ANDROID: the draft's link preview; never while editing (an edit carries no preview).
        if (composer.editing == null) LinkPreviewChip(composer.linkPreview, actions)
        composer.picked?.let { PickedSheet(it, actions) }
        if (composer.attachMenuOpen && composer.picked == null) AttachMenu(actions)
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = MsgrDimens.composerHorizontalPadding,
                    top = MsgrDimens.composerTopPadding,
                    end = MsgrDimens.composerHorizontalPadding,
                    bottom = MsgrDimens.composerBottomPadding,
                ),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.composerGap),
            // Bottom, not centre: as a draft grows (MSGR-3.12-ANDROID) the controls stay beside its last line.
            verticalAlignment = Alignment.Bottom,
        ) {
            ComposerButton(
                icon = ConversationIcons.plus,
                description = stringResource(R.string.conversation_add_attachment),
                style = ControlStyle.Surface,
                enabled = !composer.recording,
                onClick = actions::onAddAttachment,
            )
            if (composer.recording) {
                RecordingLabel(Modifier.weight(1f))
            } else {
                MessageField(composer.text, actions::onComposerChange, Modifier.weight(1f))
            }
            if (composer.text.isBlank()) {
                HoldToRecord(composer.recording, actions)
            } else {
                ComposerButton(
                    icon = ConversationIcons.send,
                    description =
                    stringResource(
                        if (composer.editing != null) R.string.conversation_save_edit else R.string.conversation_send,
                    ),
                    style = ControlStyle.Accent,
                    enabled = true,
                    onClick = actions::onSend,
                )
            }
        }
    }
}

/** The composer's control colors: surface + text (attach), accent + onAccent (mic, send), surface + muted. */
private enum class ControlStyle(
    val background: Color,
    val tint: Color,
) {
    Surface(MsgrColors.surface, MsgrColors.text),
    Accent(MsgrColors.accent, MsgrColors.onAccent),
    Subtle(MsgrColors.surface, MsgrColors.muted),
}

/** A 44dp square control with 15dp corners; disabled ones keep their name for accessibility. */
@Composable
private fun ComposerButton(
    icon: ImageVector,
    description: String,
    style: ControlStyle,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.composerControlSize)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .background(style.background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = description, tint = style.tint)
    }
}

/**
 * "Record voice message": recording runs exactly while the button is held. Release sends; a cancelled press (the
 * finger dragged off, the gesture interrupted) discards.
 *
 * A screen-reader user cannot hold (MSGR-11.22-ANDROID), so the node also carries a click action that toggles: the
 * first activation starts recording, the next stops and sends — through the SAME callbacks as the press — and while
 * [recording] a "Discard recording" custom action cancels instead.
 */
@Composable
private fun HoldToRecord(
    recording: Boolean,
    actions: ConversationActions,
) {
    val description = stringResource(R.string.conversation_record_voice)
    val clickLabel =
        stringResource(
            if (recording) R.string.conversation_record_voice_send else R.string.conversation_record_voice_start,
        )
    val recordingState = stringResource(R.string.conversation_record_voice_recording)
    val discardLabel = stringResource(R.string.conversation_record_voice_discard)
    // Keyed on Unit, reading the latest actions: starting to record recomposes the route, which builds a new actions
    // object, and a pointerInput keyed on it would cancel the press mid-hold so neither release nor cancel ran.
    val current by rememberUpdatedState(actions)
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.composerControlSize)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .background(ControlStyle.Accent.background)
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick(label = clickLabel) {
                    if (recording) current.onVoiceRelease() else current.onVoiceStart()
                    true
                }
                if (recording) {
                    stateDescription = recordingState
                    customActions =
                        listOf(
                            CustomAccessibilityAction(discardLabel) {
                                current.onVoiceCancel()
                                true
                            },
                        )
                }
            }.pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        current.onVoiceStart()
                        if (tryAwaitRelease()) current.onVoiceRelease() else current.onVoiceCancel()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = ConversationIcons.mic, contentDescription = null, tint = ControlStyle.Accent.tint)
    }
}

/** Shown in place of the field while the microphone records. */
@Composable
private fun RecordingLabel(modifier: Modifier) {
    Box(
        modifier =
        modifier
            .height(MsgrDimens.composerControlSize)
            .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
            .background(MsgrColors.surface)
            .padding(horizontal = MsgrDimens.composerFieldPadding),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(R.string.conversation_recording),
            style = MsgrTypography.body,
            color = MsgrColors.accent,
        )
    }
}

/**
 * The "Message" field: 44dp for one line, growing with the draft up to [COMPOSER_MAX_LINES] lines and scrolling
 * inside past that (MSGR-3.12-ANDROID — a single fixed-height line could not show a multi-line draft). The list
 * above is anchored at its bottom, so the growth lifts the messages with it rather than covering them. The draft is
 * never saved to the instance-state bundle: it is message text.
 */
@Composable
private fun MessageField(
    text: String,
    onChange: (String) -> Unit,
    modifier: Modifier,
) {
    BasicTextField(
        value = text,
        onValueChange = onChange,
        textStyle = MsgrTypography.body.copy(color = MsgrColors.text),
        cursorBrush = SolidColor(MsgrColors.accent),
        minLines = 1,
        maxLines = COMPOSER_MAX_LINES,
        modifier = modifier.testTag(ConversationTags.COMPOSER_FIELD),
        decorationBox = { field ->
            Box(
                modifier =
                Modifier
                    .heightIn(min = MsgrDimens.composerControlSize)
                    .clip(RoundedCornerShape(MsgrDimens.composerControlCorner))
                    .background(MsgrColors.surface)
                    .padding(
                        horizontal = MsgrDimens.composerFieldPadding,
                        vertical = MsgrDimens.composerFieldVerticalPadding,
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.conversation_message_placeholder),
                        style = MsgrTypography.body,
                        color = MsgrColors.muted,
                    )
                }
                field()
            }
        },
    )
}

/** "Replying to <name>" with the quoted excerpt, and a cancel button. */
@Composable
private fun ReplyChip(
    excerpt: String,
    fromSelf: Boolean,
    peerTitle: String,
    actions: ConversationActions,
) {
    val author = if (fromSelf) stringResource(R.string.conversation_you) else peerTitle
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.quoteCorner))
            .background(MsgrColors.surface)
            .padding(start = MsgrDimens.replyChipPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.conversation_replying_to, author),
                style = MsgrTypography.quote,
                color = MsgrColors.accent,
            )
            Text(
                text = excerpt,
                style = MsgrTypography.quote,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ComposerButton(
            icon = ConversationIcons.close,
            description = stringResource(R.string.conversation_cancel_reply),
            style = ControlStyle.Subtle,
            enabled = true,
            onClick = actions::onCancelReply,
        )
    }
}

/** The tallest the "Message" field grows before it scrolls instead (MSGR-3.12-ANDROID: one to five lines). */
private const val COMPOSER_MAX_LINES = 5

/** "Editing message" and its cancel (MSGR-5.6-ANDROID); Send then saves the field as the message's new text. */
@Composable
private fun EditingChip(actions: ConversationActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.composerHorizontalPadding)
            .clip(RoundedCornerShape(MsgrDimens.quoteCorner))
            .background(MsgrColors.surface)
            .padding(start = MsgrDimens.replyChipPadding)
            .testTag(ConversationTags.EDITING_CHIP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.conversation_editing),
            style = MsgrTypography.quote,
            color = MsgrColors.accent,
            modifier = Modifier.weight(1f),
        )
        ComposerButton(
            icon = ConversationIcons.close,
            description = stringResource(R.string.conversation_cancel_edit),
            style = ControlStyle.Subtle,
            enabled = true,
            onClick = actions::onCancelEdit,
        )
    }
}
