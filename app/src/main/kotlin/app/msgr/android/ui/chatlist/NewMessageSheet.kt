package app.msgr.android.ui.chatlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.msgr.android.R
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.chatlist.NewMessageInput
import app.msgr.core.chatlist.NewMessageTarget

/** The accent "New message" FAB from the Main artboard (56dp, above the tab bar). */
@Composable
fun NewMessageFab(onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        shape = RoundedCornerShape(MsgrDimens.fabCorner),
        containerColor = MsgrColors.accent,
        contentColor = MsgrColors.onAccent,
        modifier = Modifier.size(MsgrDimens.fabSize),
    ) {
        Icon(imageVector = ChatListIcons.pen, contentDescription = stringResource(R.string.chat_list_new_message))
    }
}

/**
 * The New-message sheet: one field taking a username or an E.164 number. Resolving either to an account needs the
 * server (MSGR-3.9-ANDROID), so until then they answer "not available yet"; when [acceptAci] is true — debug builds
 * only — a raw account id opens (or creates) the direct conversation through [onOpenAci].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageSheet(
    acceptAci: Boolean,
    onDismiss: () -> Unit,
    onOpenAci: (String) -> Unit,
) {
    // Not saveable: the field holds a person's number or name and stays out of the instance-state bundle.
    var input by remember { mutableStateOf("") }
    var unavailable by remember { mutableStateOf(false) }
    val submit: () -> Unit = {
        val target = NewMessageInput.parse(input)
        if (acceptAci && target is NewMessageTarget.Aci) {
            onOpenAci(target.aci)
        } else {
            unavailable = true
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MsgrColors.surface) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
        ) {
            Text(
                text = stringResource(R.string.chat_list_new_message),
                style = MsgrTypography.title,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
            val label =
                if (acceptAci) R.string.chat_list_new_message_label_debug else R.string.chat_list_new_message_label
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    unavailable = false
                },
                label = { Text(stringResource(label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                textStyle = MsgrTypography.body,
                modifier = Modifier.fillMaxWidth().testTag(ChatListTags.NEW_MESSAGE_FIELD),
            )
            if (unavailable) {
                Text(
                    text = stringResource(R.string.chat_list_new_message_unavailable),
                    style = MsgrTypography.caption,
                    color = MsgrColors.warn,
                )
            }
            StartButton(enabled = input.isNotBlank(), onClick = submit)
        }
    }
}

@Composable
private fun StartButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors =
        ButtonDefaults.buttonColors(
            containerColor = MsgrColors.accent,
            contentColor = MsgrColors.onAccent,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
    ) {
        Text(text = stringResource(R.string.chat_list_new_message_start), style = MsgrTypography.bodyStrong)
    }
}
