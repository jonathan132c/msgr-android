package app.msgr.android.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import app.msgr.android.BuildConfig
import app.msgr.android.device.MsgrSettingsStore
import app.msgr.android.ui.chatlist.NewMessageSheet
import app.msgr.android.ui.chatlist.rememberConversationDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Shell pieces added by MSGR-3.5-ANDROID: the New-message flow, the block_screenshots read, conversation routing.

/** The New-message sheet wired to msgr.db: a debug-build aci opens (or creates) its direct conversation. */
@Composable
internal fun NewConversation(
    navController: NavHostController,
    onClose: () -> Unit,
) {
    val dao = rememberConversationDao()
    val scope = rememberCoroutineScope()
    NewMessageSheet(
        acceptAci = BuildConfig.DEBUG,
        onDismiss = onClose,
        onOpenAci = { aci ->
            val conversations = dao ?: return@NewMessageSheet
            // Main.immediate: the DAO write resumes on its own dispatcher otherwise, and NavController must only be
            // touched on the main thread (off it, the new entry never leaves INITIALIZED and teardown crashes).
            scope.launch(Dispatchers.Main.immediate) {
                val id = conversations.createOrOpenDirect(aci)
                onClose()
                navController.openConversation(id)
            }
        },
    )
}

/** block_screenshots from the encrypted settings (default off; MSGR-3.8-ANDROID adds the switch that sets it). */
@Composable
internal fun rememberBlockScreenshots(): Boolean {
    val context = LocalContext.current.applicationContext
    return remember(context) { MsgrSettingsStore.get(context).blockScreenshots() }
}

internal fun NavHostController.openConversation(id: String) {
    navigate(MsgrRoutes.CONVERSATION.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
}
