package app.msgr.android.ui.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import app.msgr.android.R
import app.msgr.android.ui.common.ActionRow
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.chatlist.NewMessageInput
import app.msgr.core.chatlist.NewMessageTarget
import app.msgr.core.username.UsernameFailure
import app.msgr.core.username.UsernameResult
import kotlinx.coroutines.launch

/** The accent "New message" FAB from the Main artboard (56dp, above the tab bar). */
@Composable
fun NewMessageFab(onClick: () -> Unit) {
    val shape = RoundedCornerShape(MsgrDimens.fabCorner)
    val brush = accentFillBrush()
    val interactions = remember { MutableInteractionSource() }
    FloatingActionButton(
        onClick = onClick,
        shape = shape,
        // A transparent container with the accent fade drawn as the content's own 56dp fill (MSGR-27.11-ANDROID),
        // so the FAB's elevation shadow stays beneath an opaque fill; same size.
        containerColor = Color.Transparent,
        contentColor = MsgrColors.onAccent,
        interactionSource = interactions,
        // MSGR-27.2-ANDROID: the Surface clips its content to the shape, so the 1dp press growth is drawn out here,
        // around the inner fill, from the FAB's own presses.
        modifier =
        Modifier
            .size(MsgrDimens.fabSize)
            .pressFill(brush, shape, interactions, drawAtRest = false),
    ) {
        Box(
            modifier = Modifier.size(MsgrDimens.fabSize).background(brush, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = ChatListIcons.pen, contentDescription = stringResource(R.string.chat_list_new_message))
        }
    }
}

/**
 * The New-message sheet: one field taking a username or an E.164 number. A username ("rowan.42") is looked up through
 * [resolveUsername] (MSGR-3.9-ANDROID): a match opens (or creates) the direct conversation with that account through
 * [onOpenAci], no match reads "No one has that username". People are found by number through the "Find contacts" row
 * at the top ([onFindContacts], MSGR-2.8-ANDROID), so a typed number points there; "New group" opens [onNewGroup]
 * (MSGR-6.2-ANDROID). When [acceptAci] is true — debug
 * builds only — a raw account id opens its conversation directly.
 */
// detekt LongParameterList: the sheet's callbacks, each a distinct way out of it; the flags and lookup are seams.
@Suppress("LongParameterList")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewMessageSheet(
    acceptAci: Boolean,
    onDismiss: () -> Unit,
    onOpenAci: (String) -> Unit,
    resolveUsername: suspend (String) -> UsernameResult<String?>,
    onFindContacts: () -> Unit = {},
    onNewGroup: () -> Unit = {},
) {
    // Not saveable: the field holds a person's number or name and stays out of the instance-state bundle.
    var input by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val submit: () -> Unit = {
        when (val target = NewMessageInput.parse(input)) {
            is NewMessageTarget.Aci ->
                if (acceptAci) onOpenAci(target.aci) else problem = R.string.chat_list_new_message_unavailable
            is NewMessageTarget.Username -> {
                busy = true
                problem = null
                scope.launch {
                    problem = lookUp(target.username, resolveUsername, onOpenAci)
                    busy = false
                }
            }
            else -> problem = R.string.chat_list_new_message_unavailable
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
            FindContactsRow(onFindContacts)
            SheetRow(R.string.group_new, ChatListTags.NEW_GROUP, onNewGroup)
            val label =
                if (acceptAci) R.string.chat_list_new_message_label_debug else R.string.chat_list_new_message_label
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    problem = null
                },
                label = { Text(stringResource(label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                textStyle = MsgrTypography.body,
                modifier = Modifier.fillMaxWidth().testTag(ChatListTags.NEW_MESSAGE_FIELD),
            )
            problem?.let { ProblemLine(it) }
            StartButton(enabled = input.isNotBlank() && !busy, onClick = submit)
        }
    }
}

/** Resolves [username]: on a match opens its conversation and returns null, otherwise the problem to show. */
private suspend fun lookUp(
    username: String,
    resolveUsername: suspend (String) -> UsernameResult<String?>,
    onOpenAci: (String) -> Unit,
): Int? = when (val result = resolveUsername(username)) {
    is UsernameResult.Success -> {
        val aci = result.value
        if (aci != null) onOpenAci(aci)
        if (aci != null) null else R.string.chat_list_new_message_no_user
    }
    is UsernameFailure -> R.string.chat_list_new_message_lookup_failed
}

/** "Find contacts": the one way into address-book discovery, and the only place READ_CONTACTS is asked for. */
@Composable
private fun FindContactsRow(onClick: () -> Unit) {
    SheetRow(R.string.chat_list_find_contacts, ChatListTags.FIND_CONTACTS, onClick)
}

/** An accent action row of the sheet ("Find contacts", "New group" — MSGR-6.2-ANDROID): the shared [ActionRow]. */
@Composable
private fun SheetRow(
    label: Int,
    tag: String,
    onClick: () -> Unit,
) {
    ActionRow(label = stringResource(label), tag = tag, onClick = onClick)
}

@Composable
private fun ProblemLine(problem: Int) {
    Text(
        text = stringResource(problem),
        style = MsgrTypography.caption,
        color = MsgrColors.warn,
        modifier = Modifier.testTag(ChatListTags.NEW_MESSAGE_PROBLEM),
    )
}

@Composable
private fun StartButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = accentButtonColors(),
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .accentFill(accentFillBrush(), ButtonDefaults.shape, enabled),
    ) {
        Text(text = stringResource(R.string.chat_list_new_message_start), style = MsgrTypography.bodyStrong)
    }
}
