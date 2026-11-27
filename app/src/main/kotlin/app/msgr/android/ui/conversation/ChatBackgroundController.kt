package app.msgr.android.ui.conversation

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlChatBackgroundStore
import app.msgr.android.log.MsgrLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * One conversation's chat background (MSGR-29.1-ANDROID), kept out of ConversationRoute: the decoded [image] the
 * screen draws behind its message list, re-read from msgr.db's conversation_backgrounds after every write; [change]
 * opens the system photo picker (images only, no permission needed) and stores the chosen photo, re-encoded by
 * [ChatBackgroundImage]; [remove] restores the default. A cancelled pick changes nothing; a photo that cannot be
 * re-encoded leaves the current background as it was and says so. Main thread only.
 */
// InjectDispatcher: decoding and re-encoding a photo is file and CPU work that belongs on IO.
@Suppress("InjectDispatcher")
internal class ChatBackgroundController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val conversationId: String,
    private val clock: () -> Long,
) {
    /** The decoded background, or null for the default. */
    var image by mutableStateOf<ImageBitmap?>(null)
        internal set

    /** msgr.db's background store once it is open; null before, or when it could not be opened. */
    internal var store by mutableStateOf<SqlChatBackgroundStore?>(null)

    /** Set by [rememberChatBackground] to the photo picker's launcher. */
    internal var launchPicker: () -> Unit = {}

    /** "Change chat background": the system photo picker. */
    fun change() = launchPicker()

    /** "Remove chat background": back to the default. */
    fun remove() {
        scope.launch { guarded("chat_background_remove_failed") { openStore().removeAsync(conversationId) } }
    }

    /** The picker's answer: null when the user cancelled it, which changes nothing. */
    fun onPicked(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val jpeg = withContext(Dispatchers.IO) { prepare(uri) }
            if (jpeg == null) {
                Toast.makeText(context, R.string.conversation_background_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            guarded("chat_background_set_failed") { openStore().setAsync(conversationId, jpeg, clock()) }
        }
    }

    /** The store, waiting for msgr.db to open rather than dropping a choice made in the first frames. */
    private suspend fun openStore(): SqlChatBackgroundStore = snapshotFlow { store }.filterNotNull().first()

    private fun prepare(uri: Uri): ByteArray? = try {
        ChatBackgroundImage.prepare {
            context.contentResolver.openInputStream(uri) ?: throw IOException("no stream for the picked photo")
        }
    } catch (e: IOException) {
        MsgrLogger.error(TAG, "chat_background_prepare_failed", e)
        null
    } catch (e: SecurityException) {
        MsgrLogger.error(TAG, "chat_background_prepare_failed", e)
        null
    }

    private suspend fun guarded(
        event: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (
            // detekt TooGenericExceptionCaught: any store failure (SQLCipher, I/O) is reported the same way.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(TAG, event, e)
        }
    }

    companion object {
        private const val TAG = "msgr.conversation"

        /** [jpeg] decoded for the screen on IO, or null when it is no image. */
        suspend fun decode(jpeg: ByteArray?): ImageBitmap? = jpeg?.let {
            withContext(Dispatchers.IO) { ChatBackgroundImage.decode(it)?.asImageBitmap() }
        }
    }
}

/**
 * The [ChatBackgroundController] of conversation [conversationId], with its photo picker wired and its image following
 * msgr.db. A new conversation id starts from the default background, never the previous conversation's.
 */
@Composable
internal fun rememberChatBackground(
    conversationId: String,
    clock: () -> Long,
): ChatBackgroundController {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val controller = remember(conversationId) { ChatBackgroundController(context, scope, conversationId, clock) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { controller.onPicked(it) }
    controller.launchPicker = {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val store by produceState<SqlChatBackgroundStore?>(initialValue = null, context) { value = openStore(context) }
    LaunchedEffect(controller, store) {
        val ready = store ?: return@LaunchedEffect
        controller.store = ready
        ready.changes(conversationId).collect { controller.image = ChatBackgroundController.decode(it) }
    }
    return controller
}

private suspend fun openStore(context: Context): SqlChatBackgroundStore? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).backgrounds }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error("msgr.conversation", "chat_background_db_open_failed", e)
    null
}
