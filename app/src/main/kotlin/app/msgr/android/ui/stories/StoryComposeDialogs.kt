package app.msgr.android.ui.stories

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.stories.StoryLinkError

/**
 * "Discard this story?" (MSGR-23.8-ANDROID): Cancel or Back with something typed or picked. A dialog is its own window
 * that the screen's FLAG_SECURE does not reach, so it sets SecureFlagPolicy.SecureOn itself, like UsernameDeleteDialog.
 */
@Composable
internal fun DiscardDialog(
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = MsgrColors.surface,
        title = { Text(stringResource(R.string.story_compose_discard_title), style = MsgrTypography.title) },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.story_compose_discard), color = MsgrColors.warn)
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.story_compose_keep_editing))
            }
        },
        modifier = Modifier.testTag(StoryComposeTags.DISCARD_DIALOG),
    )
}

/**
 * "Add link" (MSGR-23.8-ANDROID): one https link with a host. [onSet] applies it and answers why it was refused, which
 * the dialog shows as "Use an https link" without closing; an accepted link closes it.
 */
@Composable
internal fun AddLinkDialog(
    onSet: (String) -> StoryLinkError?,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<StoryLinkError?>(null) }
    val label = stringResource(R.string.story_compose_link_field)
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = MsgrColors.surface,
        title = { Text(stringResource(R.string.story_compose_add_link), style = MsgrTypography.title) },
        text = {
            Column {
                BasicTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MsgrColors.border, RoundedCornerShape(StoryComposeDimens.captionRadius))
                        .padding(StoryComposeDimens.captionPadding)
                        .semantics { contentDescription = label }
                        .testTag(StoryComposeTags.LINK_FIELD),
                    singleLine = true,
                    textStyle = StoryComposeDimens.dialogFieldStyle.copy(color = MsgrColors.text),
                    cursorBrush = SolidColor(MsgrColors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (error != null) {
                    Text(
                        stringResource(R.string.story_compose_link_error),
                        style = MsgrTypography.caption,
                        color = MsgrColors.warn,
                        modifier = Modifier.padding(top = StoryComposeDimens.cardHeaderBottom),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    error = onSet(input)
                    if (error == null) onDismiss()
                },
                modifier = Modifier.pressRaised(),
            ) {
                Text(stringResource(R.string.story_compose_link_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.story_compose_cancel))
            }
        },
    )
}
