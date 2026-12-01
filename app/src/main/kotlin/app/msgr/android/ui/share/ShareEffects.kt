package app.msgr.android.ui.share

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.ConversationDao
import app.msgr.android.share.PendingShare
import app.msgr.android.ui.chatlist.openConversationDao
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.flow.flowOf

/**
 * The shell half of the share handoff (MSGR-28.3-ANDROID): while a share from another app waits for a conversation
 * ([PendingShare]), the conversation picker shows over the shell. MsgrShell composes only after the app lock is
 * unlocked and onboarding is done, so neither ever shows it. A pick records the conversation for the share and
 * opens it through [onOpenConversation]; dismissing drops the share. Nothing is sent from here.
 */
@Composable
internal fun ShareEffects(onOpenConversation: (String) -> Unit) {
    val share by PendingShare.share.collectAsState()
    val waiting = share?.takeIf { it.conversationId == null }
    if (waiting != null) {
        val context = LocalContext.current.applicationContext
        var attempt by remember { mutableIntStateOf(0) }
        // null while msgr.db opens; a failed open is its own state with Try again, never an empty sheet for good.
        val load by produceState<ShareLoad?>(initialValue = null, context, attempt) {
            value = null
            value = openConversationDao(context, "share_db_open_failed")?.let(ShareLoad::Ready) ?: ShareLoad.Failed
        }
        val dao = (load as? ShareLoad.Ready)?.dao
        val rows by remember(dao) {
            dao?.conversations ?: flowOf(null)
        }.collectAsState(initial = null as List<ConversationRow>?)
        SharePickerSheet(
            targets = rows?.let(::shareTargets),
            failed = load == ShareLoad.Failed,
            onRetry = { attempt++ },
            onPick = { id -> if (PendingShare.choose(waiting, id)) onOpenConversation(id) },
            onDismiss = { PendingShare.consume(waiting) },
        )
    }
}

/** The picker's msgr.db open: [Ready] with its DAO, or [Failed]. */
private sealed interface ShareLoad {
    data class Ready(val dao: ConversationDao) : ShareLoad

    data object Failed : ShareLoad
}

/**
 * The conversation half (MSGR-28.3-ANDROID): while this conversation's screen is [active] (resumed), content chosen
 * for [conversationId] is taken from [PendingShare] exactly once — text to [onText] (the composer), a photo's Uri to
 * [onImage] (the attachment preview sheet). Only the visible screen takes it, so a stopped copy of the same
 * conversation in another task never does. The user still taps Send: the normal encrypted path does the rest.
 */
@Composable
internal fun ReceiveShare(
    conversationId: String,
    active: Boolean,
    onText: (String) -> Unit,
    onImage: (Uri) -> Unit,
) {
    val text by rememberUpdatedState(onText)
    val image by rememberUpdatedState(onImage)
    LaunchedEffect(conversationId, active) {
        if (!active) return@LaunchedEffect
        PendingShare.share.collect { share ->
            if (share?.conversationId != conversationId) return@collect
            when (val content = PendingShare.take(conversationId)) {
                is PendingShare.Content.Text -> text(content.text)
                is PendingShare.Content.Image -> image(content.uri)
                null -> Unit
            }
        }
    }
}
