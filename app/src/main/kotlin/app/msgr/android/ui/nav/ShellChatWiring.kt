package app.msgr.android.ui.nav

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.chatlist.NewMessageSheet
import app.msgr.android.ui.chatlist.openDao
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.privacy.NavRow
import app.msgr.android.ui.privacy.PrivacyRoute
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.safety.SafetyNumberRoute
import app.msgr.android.ui.username.UsernameRoute
import app.msgr.core.settings.Settings
import app.msgr.core.username.DefaultUsernameClient
import app.msgr.core.username.UsernameClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Shell pieces added by MSGR-3.5-ANDROID (the New-message flow, conversation routing), MSGR-3.8-ANDROID (the
// privacy settings and the block_screenshots read they feed) and MSGR-3.9-ANDROID (the Settings → Username route).

/**
 * The New-message sheet wired to msgr.db and the username lookup (MSGR-3.9-ANDROID): a resolved username — or, in a
 * debug build, a raw aci — opens (or creates) its direct conversation. The lookup runs on [io].
 */
@Composable
internal fun NewConversation(
    navController: NavHostController,
    onClose: () -> Unit,
    usernameClient: UsernameClient = remember { DefaultUsernameClient(MsgrHttp, MsgrLogger) },
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val dao = rememberConversationDao()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    NewMessageSheet(
        acceptAci = BuildConfig.DEBUG,
        onDismiss = onClose,
        onOpenAci = { aci ->
            // Main.immediate: the DAO write resumes on its own dispatcher otherwise, and NavController must only be
            // touched on the main thread (off it, the new entry never leaves INITIALIZED and teardown crashes).
            scope.launch(Dispatchers.Main.immediate) {
                // The sheet's DAO handle opens asynchronously; a tap that lands before it arrives opens it here
                // rather than being silently dropped (MSGR-11.22-ANDROID: the debug-aci instrumented test flaked).
                val conversations = dao ?: openDao(context) ?: return@launch
                val id = conversations.createOrOpenDirect(aci)
                onClose()
                navController.openConversation(id)
            }
        },
        resolveUsername = { name -> withContext(io) { usernameClient.resolve(name) } },
    )
}

/**
 * block_screenshots from msgr.db's settings table (MSGR-3.8-ANDROID), followed live so flipping the Privacy switch
 * sets or clears FLAG_SECURE at once on every shell screen. msgr.db opens off the main thread; until the value has
 * actually been read it is ON (secure until read, MSGR-11.15-ANDROID), so a shell with Block screenshots on is never
 * drawn unprotected, and one with it off clears FLAG_SECURE as soon as the stored false arrives. A failed open keeps
 * the window secure — the fail-closed direction.
 */
@Composable
internal fun rememberBlockScreenshots(): Boolean {
    val settings = rememberPrivacySettings()
    val block by remember(settings) { settings?.blockScreenshots ?: flowOf(true) }.collectAsState(initial = true)
    return block
}

/**
 * msgr.db's typed [Settings], opened off the main thread on the single-writer dispatcher; null while it opens or when
 * it cannot be opened (logged as an event, never shown — the next composition retries). Same shape as
 * rememberConversationDao.
 */
@Composable
internal fun rememberPrivacySettings(): Settings? {
    val context = LocalContext.current.applicationContext
    val settings by produceState<Settings?>(initialValue = null, context) { value = openSettings(context) }
    return settings
}

internal suspend fun openSettings(context: Context): Settings? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).privacy }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(SETTINGS_LOG_TAG, "settings_db_open_failed", e)
    null
}

private const val SETTINGS_LOG_TAG = "msgr.settings"

internal fun NavHostController.openConversation(id: String) {
    navigate(MsgrRoutes.CONVERSATION.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
}

/** Opens "Verify safety number" for conversation [id]'s peer (MSGR-2.6-ANDROID). */
internal fun NavHostController.openSafetyNumber(id: String) {
    navigate(MsgrRoutes.SAFETY_NUMBER.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
}

/** A conversation and its safety-number screen, registered inside [MsgrShell]'s NavHost. */
internal fun NavGraphBuilder.conversationDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CONVERSATION) { entry ->
        val id = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty()
        ConversationRoute(
            conversationId = id,
            lifecycle = entry.lifecycle,
            onBack = { navController.popBackStack() },
            onOpenSafetyNumber = { navController.openSafetyNumber(id) },
        )
    }
    // Back pops to the conversation, like the system Back.
    composable(MsgrRoutes.SAFETY_NUMBER) { entry ->
        SafetyNumberRoute(
            conversationId = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty(),
            onBack = { navController.popBackStack() },
            lifecycleOwner = entry,
        )
    }
}

/** The Settings tab and its Settings → Privacy → Username destinations, registered inside [MsgrShell]'s NavHost. */
internal fun NavGraphBuilder.settingsDestinations(navController: NavHostController) {
    composable(MsgrRoutes.SETTINGS) {
        TabTitleScreen(TopLevelTab.Settings.label) {
            NavRow(
                label = stringResource(R.string.settings_privacy_row),
                onClick = { navController.navigate(MsgrRoutes.SETTINGS_PRIVACY) },
                modifier = Modifier.testTag(PrivacyTags.SETTINGS_PRIVACY_ROW),
            )
        }
    }
    // "Back to chats" does what it says; the system Back still pops to the Settings tab.
    composable(MsgrRoutes.SETTINGS_PRIVACY) {
        PrivacyRoute(
            onBack = { navController.navigateToTab(TopLevelTab.Chats) },
            onOpenUsername = { navController.navigate(MsgrRoutes.SETTINGS_USERNAME) },
        )
    }
    // "Back to privacy" pops back to the Privacy screen, like the system Back.
    composable(MsgrRoutes.SETTINGS_USERNAME) {
        UsernameRoute(onBack = { navController.popBackStack() })
    }
}
