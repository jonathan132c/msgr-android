package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import app.msgr.android.R
import app.msgr.android.ui.theme.StoryViewerDimens

/**
 * The reply bar's state (MSGR-23.5-ANDROID): the author's first name and the draft the route owns. [draft] is read only
 * inside the field (MSGR-11.187-ANDROID), like [StoryViewerUi.progress], so a keystroke recomposes the field alone,
 * never the open viewer and its stage.
 */
data class StoryReplyUi(
    val firstName: String,
    val draft: () -> String,
)

/** The reply bar's events: the draft changed, the field gained/lost focus, Send, and React with an emoji. */
data class StoryReplyActions(
    val onDraft: (String) -> Unit,
    val onFocus: (Boolean) -> Unit,
    val onSend: () -> Unit,
    val onReact: (String) -> Unit,
)

/** The three React emoji of the artboard, in order. */
internal val STORY_REACTIONS = listOf("❤️", "😂", "🔥")

/**
 * The StoryViewer artboard's reply bar, drawn in the stage's 96 dp bottom reservation: one 48 dp field ("Reply to
 * <First name>…", Send on the keyboard's action) and three 44 dp round React buttons. Stateless; the route pauses the
 * story while the field is focused and sends.
 */
@Composable
internal fun StoryReplyBar(
    ui: StoryReplyUi,
    actions: StoryReplyActions,
    modifier: Modifier = Modifier,
) {
    val d = StoryViewerDimens
    Box(modifier.fillMaxWidth().height(d.replyReservation).testTag(StoryViewerTags.REPLY_BAR)) {
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(start = d.side, end = d.side, bottom = d.replyBottom),
            horizontalArrangement = Arrangement.spacedBy(d.replyGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReplyField(ui, actions, Modifier.weight(1f))
            STORY_REACTIONS.forEach { emoji -> ReactButton(emoji) { actions.onReact(emoji) } }
        }
    }
}

@Composable
private fun ReplyField(
    ui: StoryReplyUi,
    actions: StoryReplyActions,
    modifier: Modifier,
) {
    val d = StoryViewerDimens
    val colors = d.colors
    val placeholder = stringResource(R.string.story_reply_placeholder, ui.firstName)
    val draft = ui.draft()
    BasicTextField(
        value = draft,
        onValueChange = actions.onDraft,
        singleLine = true,
        textStyle = d.replyStyle.copy(color = colors.ink),
        cursorBrush = SolidColor(colors.ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { actions.onSend() }),
        modifier =
        modifier
            .height(d.replyField)
            .border(d.replyFieldBorder, colors.replyOutline, RoundedCornerShape(d.replyFieldRadius))
            .onFocusChanged { actions.onFocus(it.isFocused) }
            // The placeholder is drawn only while the draft is empty; this keeps "Reply to <Name>…" as the label.
            .semantics { contentDescription = placeholder }
            .testTag(StoryViewerTags.REPLY_FIELD),
        decorationBox = { field ->
            Box(Modifier.padding(horizontal = d.replyFieldSide), contentAlignment = Alignment.CenterStart) {
                if (draft.isEmpty()) {
                    Text(
                        placeholder,
                        style = d.replyStyle,
                        color = colors.replyPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(StoryViewerTags.REPLY_PLACEHOLDER),
                    )
                }
                field()
            }
        },
    )
}

@Composable
private fun ReactButton(
    emoji: String,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.story_reply_react, emoji)
    Box(
        Modifier.size(StoryViewerDimens.reactButton)
            .clip(CircleShape)
            .background(StoryViewerDimens.colors.reactFill)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                testTag = StoryViewerTags.react(emoji)
                contentDescription = label
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(emoji, style = StoryViewerDimens.reactStyle)
    }
}
