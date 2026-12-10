package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.messaging.ConversationDisbands
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class ConversationRemoval(
    private val app: Context,
    private val runtime: MessagingRuntime?,
    private val scope: CoroutineScope,
) {
    var target by mutableStateOf<Pair<ConversationRow, Boolean>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun ask(row: ConversationRow, disband: Boolean) {
        if (!busy) {
            target = row to disband
            failed = false
            if (!disband && row.kind == ConversationKind.Self) confirm()
        }
    }

    fun dismiss() {
        if (!busy) target = null
    }

    fun confirm() {
        val (row, disband) = target ?: return
        if (busy) return
        busy = true
        scope.launch {
            val success = Messaging.guarded("conversation_remove_failed") {
                val active = runtime ?: Messaging.get(app) ?: return@guarded false
                if (disband) {
                    ConversationDisbands.disband(app, active, row)
                } else {
                    ConversationDisbands.deleteLocal(app, active, row.id)
                    true
                }
            } == true
            busy = false
            failed = !success
            if (success) dismiss()
        }
    }
}

@Composable
internal fun rememberConversationRemoval(app: Context, runtime: MessagingRuntime?): ConversationRemoval {
    val scope = rememberCoroutineScope()
    val removal = remember(app, runtime, scope) { ConversationRemoval(app, runtime, scope) }
    ConversationRemovalDialog(removal)
    return removal
}

@Composable
private fun ConversationRemovalDialog(removal: ConversationRemoval) {
    val (row, disband) = removal.target ?: return
    if (row.kind == ConversationKind.Self && !removal.failed) return
    val body = when {
        removal.failed -> R.string.chat_list_removal_failed
        !disband -> R.string.chat_list_delete_body
        row.kind == ConversationKind.Group -> R.string.group_disband_body
        else -> R.string.chat_list_disband_direct_body
    }
    AlertDialog(
        onDismissRequest = removal::dismiss,
        title = {
            val title = if (disband) {
                stringResource(R.string.group_disband_title, row.title.orEmpty())
            } else {
                stringResource(R.string.chat_list_delete_title)
            }
            Text(title)
        },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(enabled = !removal.busy, onClick = removal::confirm) {
                Text(stringResource(if (disband) R.string.group_disband_confirm else R.string.chat_list_delete))
            }
        },
        dismissButton = {
            TextButton(enabled = !removal.busy, onClick = removal::dismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
