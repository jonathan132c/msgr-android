package app.msgr.android.ui.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.conversation.rememberBlockScreenshotsSetting
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.groups.GroupInfoState
import app.msgr.core.groups.GroupMessageFilters
import app.msgr.core.messaging.MessageRow
import app.msgr.core.screenshots.ScreenshotPrivacy
import kotlinx.coroutines.flow.emptyFlow

/** How many of the group's newest messages the Mentions and Search lists read: a bounded, on-device window. */
private const val LOCAL_WINDOW = 500

/** Group info's overlays (MSGR-6.2-ANDROID): the Edit dialog, and the on-device Mentions / Search lists. */
@Composable
internal fun GroupPanels(
    panel: GroupPanel?,
    state: GroupInfoState,
    runtime: MessagingRuntime?,
    onEdit: (name: String, description: String) -> Unit,
    onClose: () -> Unit,
) {
    when (panel) {
        GroupPanel.Edit -> EditDialog(state, onEdit, onClose)
        GroupPanel.Mentions, GroupPanel.Search ->
            MessagesDialog(panel, state.groupId, state.blockScreenshotters, runtime, onClose)
        null -> Unit
    }
}

/** "Edit": the group name and description, sealed into the group state by the runtime. */
@Composable
private fun EditDialog(
    state: GroupInfoState,
    onSave: (name: String, description: String) -> Unit,
    onClose: () -> Unit,
) {
    // Not saveable: the name and description are group state, kept out of the instance-state bundle.
    var name by remember { mutableStateOf(state.title) }
    var description by remember { mutableStateOf(state.description) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.group_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.group_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.group_description)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    onClose()
                    onSave(name, description)
                },
                modifier = Modifier.pressRaised(enabled = name.isNotBlank()),
            ) { Text(stringResource(R.string.group_save)) }
        },
        dismissButton = {
            TextButton(onClick = onClose, modifier = Modifier.pressRaised()) {
                Text(stringResource(R.string.group_cancel))
            }
        },
        containerColor = MsgrColors.surface,
    )
}

/**
 * Mentions (messages that mention this account by its profile name) or Search (a typed filter), over this device's
 * stored messages of the group only. MSGR-33.9-ANDROID: while the group is locked on this phone ([requiresBlocking] and
 * Block screenshots not on — or not read yet) both lists are empty and nothing of the group is even read.
 */
@Composable
private fun MessagesDialog(
    panel: GroupPanel,
    groupId: String,
    requiresBlocking: Boolean,
    runtime: MessagingRuntime?,
    onClose: () -> Unit,
) {
    val locked = ScreenshotPrivacy.locked(rememberBlockScreenshotsSetting(), requiresBlocking)
    val messages by remember(runtime, groupId, locked) {
        val window = runtime?.dao?.observeMessages(groupId, LOCAL_WINDOW)
        if (locked || window == null) emptyFlow<List<MessageRow>>() else window
    }.collectAsState(initial = emptyList())
    val self by remember(runtime) { runtime?.db?.profiles?.self ?: emptyFlow() }.collectAsState(initial = null)
    var query by remember { mutableStateOf("") }
    val search = panel == GroupPanel.Search
    val shown =
        if (locked) {
            emptyList<MessageRow>()
        } else if (search) {
            GroupMessageFilters.search(messages, query)
        } else {
            GroupMessageFilters.mentioning(messages, runtime?.selfAci.orEmpty(), listOfNotNull(self?.name))
        }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(stringResource(if (search) R.string.group_search_title else R.string.group_mentions_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing)) {
                if (search) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.group_search_field)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                MessageList(shown, if (search) R.string.group_search_empty else R.string.group_mentions_empty)
            }
        },
        confirmButton = { CloseButton(onClose) },
        containerColor = MsgrColors.surface,
    )
}

@Composable
private fun MessageList(
    rows: List<MessageRow>,
    empty: Int,
) {
    if (rows.isEmpty()) {
        Text(stringResource(empty), style = MsgrTypography.body, color = MsgrColors.muted)
        return
    }
    LazyColumn {
        items(rows, key = { it.id }) { row ->
            Text(
                text = row.body.orEmpty(),
                style = MsgrTypography.body,
                color = MsgrColors.text,
                modifier = Modifier.fillMaxWidth().heightIn(min = MsgrDimens.groupPermissionRowHeight),
            )
        }
    }
}

/** "That did not go through": a refused or failed group action. */
@Composable
internal fun ProblemDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(stringResource(R.string.group_action_failed)) },
        confirmButton = { CloseButton(onClose) },
        containerColor = MsgrColors.surface,
    )
}

/** A dialog's "Close", with the raised press of a no-fill button (MSGR-27.2-ANDROID). */
@Composable
private fun CloseButton(onClose: () -> Unit) {
    TextButton(onClick = onClose, modifier = Modifier.pressRaised()) { Text(stringResource(R.string.group_close)) }
}
