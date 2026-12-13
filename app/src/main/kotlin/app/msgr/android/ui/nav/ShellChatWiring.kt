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
import app.msgr.android.calls.CallLaunch
import app.msgr.android.calls.CallRequest
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.appearance.AppearanceRoute
import app.msgr.android.ui.appearance.AppearanceTags
import app.msgr.android.ui.backups.BackupsRoute
import app.msgr.android.ui.chatlist.NewMessageSheet
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.contacts.FindContactsRoute
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.DefaultTimerRoute
import app.msgr.android.ui.conversation.TimerRoute
import app.msgr.android.ui.privacy.BlockedUsersRoute
import app.msgr.android.ui.privacy.NavRow
import app.msgr.android.ui.privacy.PrivacyRoute
import app.msgr.android.ui.privacy.PrivacyTags
import app.msgr.android.ui.profile.ProfileRoute
import app.msgr.android.ui.profile.ProfileTags
import app.msgr.android.ui.safety.SafetyNumberRoute
import app.msgr.android.ui.username.UsernameRoute
import app.msgr.core.camera.CameraDestination
import app.msgr.core.settings.Settings
import app.msgr.core.username.DefaultUsernameClient
import app.msgr.core.username.UsernameClient
import app.msgr.core.username.UsernameResult
import app.msgr.core.username.UsernameRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Shell pieces added by MSGR-3.5-ANDROID (the New-message flow, conversation routing), MSGR-3.8-ANDROID (the
// privacy settings and the block_screenshots read they feed), MSGR-3.9-ANDROID (the Settings → Username route),
// MSGR-2.8-ANDROID (Settings → Profile, and Find contacts from the New-message sheet) and MSGR-5.2-ANDROID (the Timer
// screen, from a conversation's header and from Privacy's default timer row).

/**
 * The New-message sheet wired to msgr.db and the username lookup (MSGR-3.9-ANDROID): a resolved username — or, in a
 * debug build, a raw aci — opens (or creates) its direct conversation. The lookup runs on [io]. A resolved username is
 * recorded as the contact's fallback title (MSGR-2.8-ANDROID) before the conversation opens, and "Find contacts" opens
 * address-book discovery.
 */
@Composable
internal fun NewConversation(
    navController: NavHostController,
    onClose: () -> Unit,
    usernameClient: UsernameClient = remember { DefaultUsernameClient(MsgrHttp, MsgrLogger) },
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val dao = rememberConversationDao()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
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
        resolveUsername = { name ->
            withContext(io) { usernameClient.resolve(name) }.also { result ->
                val aci = (result as? UsernameResult.Success)?.value
                if (aci != null) recordUsername(context, aci, UsernameRules.canonical(name))
            }
        },
        onFindContacts = {
            onClose()
            navController.navigate(MsgrRoutes.FIND_CONTACTS)
        },
        onNewGroup = {
            onClose()
            navController.navigate(MsgrRoutes.CREATE_GROUP)
        },
    )
}

/** Records [username] as [aci]'s fallback title; a failure only leaves the title as the aci, so it is logged. */
private suspend fun recordUsername(
    context: Context,
    aci: String,
    username: String,
) {
    try {
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
        db.profiles.recordUsernameAsync(aci, username)
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: any SQLCipher or Keystore failure is reported the same way.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(SETTINGS_LOG_TAG, "username_record_failed", e)
    }
}

/** Find contacts (MSGR-2.8-ANDROID), registered inside [MsgrShell]'s NavHost; a match opens its conversation. */
internal fun NavGraphBuilder.contactsDestinations(navController: NavHostController) {
    composable(MsgrRoutes.FIND_CONTACTS) {
        FindContactsRoute(
            onBack = { navController.popBackStack() },
            onOpenConversation = { id ->
                navController.popBackStack()
                navController.openConversation(id)
            },
        )
    }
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

/**
 * A conversation and its contact profile (MSGR-18.1-ANDROID), safety-number and Timer screens, registered inside
 * [MsgrShell]'s NavHost.
 */
internal fun NavGraphBuilder.conversationDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CONVERSATION) { entry ->
        val id = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty()
        ConversationRoute(
            conversationId = id,
            lifecycle = entry.lifecycle,
            onBack = { navController.popBackStack() },
            // The changed-identity banner's link still opens Verify directly; the header opens the contact profile.
            onOpenSafetyNumber = { navController.openSafetyNumber(id) },
            onOpenContactProfile = { navController.openContactProfile(id) },
            onOpenTimer = {
                navController.navigate(MsgrRoutes.TIMER.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
            },
            onOpenGroupInfo = { navController.openGroup(MsgrRoutes.GROUP_INFO, id) },
            onOpenGroupTimer = { navController.openGroup(MsgrRoutes.GROUP_TIMER, id) },
            // MSGR-8.2-ANDROID: CallLaunchEffect opens the call screen, which places the call.
            onStartCall = { peer, video -> CallLaunch.request(CallRequest.Outgoing(peer, video)) },
            // MSGR-31.21-ANDROID: the one camera route, whose review sends straight back to this conversation.
            onOpenCamera = {
                navController.navigate(cameraRoute(CameraDestination.Conversation(id))) { launchSingleTop = true }
            },
        )
    }
    contactProfileDestination(navController)
    // "Back to conversation" pops back to it, like the system Back; its header re-reads the timer.
    composable(MsgrRoutes.TIMER) { entry ->
        TimerRoute(
            conversationId = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty(),
            onBack = { navController.popBackStack() },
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

/**
 * The Settings tab and its Profile, Privacy → Username and Appearance (MSGR-25.2-ANDROID) destinations, registered
 * inside [MsgrShell]'s NavHost.
 */
internal fun NavGraphBuilder.settingsDestinations(navController: NavHostController) {
    composable(MsgrRoutes.SETTINGS) {
        TabTitleScreen(TopLevelTab.Settings.label) {
            NavRow(
                label = stringResource(R.string.settings_profile_row),
                onClick = { navController.navigate(MsgrRoutes.SETTINGS_PROFILE) },
                modifier = Modifier.testTag(ProfileTags.SETTINGS_PROFILE_ROW),
            )
            NavRow(
                label = stringResource(R.string.settings_privacy_row),
                onClick = { navController.navigate(MsgrRoutes.SETTINGS_PRIVACY) },
                modifier = Modifier.testTag(PrivacyTags.SETTINGS_PRIVACY_ROW),
            )
            // MSGR-25.2-ANDROID: System / Light / Dark.
            NavRow(
                label = stringResource(R.string.settings_appearance_row),
                onClick = { navController.navigate(MsgrRoutes.SETTINGS_APPEARANCE) },
                modifier = Modifier.testTag(AppearanceTags.SETTINGS_APPEARANCE_ROW),
            )
        }
    }
    // "Back to settings" pops back to the Settings tab, like the system Back.
    composable(MsgrRoutes.SETTINGS_APPEARANCE) {
        AppearanceRoute(onBack = { navController.popBackStack() })
    }
    // "Back to chats" does what it says; the system Back still pops to the Settings tab.
    composable(MsgrRoutes.SETTINGS_PRIVACY) {
        PrivacyRoute(
            onBack = { navController.navigateToTab(TopLevelTab.Chats) },
            onOpenUsername = { navController.navigate(MsgrRoutes.SETTINGS_USERNAME) },
            onOpenBlockedUsers = { navController.navigate(MsgrRoutes.SETTINGS_BLOCKED) },
            onOpenDefaultTimer = { navController.navigate(MsgrRoutes.SETTINGS_DEFAULT_TIMER) },
            onOpenBackups = { navController.navigate(MsgrRoutes.SETTINGS_BACKUPS) },
            onOpenLinkedDevices = { navController.navigate(MsgrRoutes.SETTINGS_LINKED_DEVICES) },
        )
    }
    linkedDevicesDestinations(navController)
    // MSGR-9.2-ANDROID: "Back to privacy" pops back to the Privacy screen, like the system Back.
    composable(MsgrRoutes.SETTINGS_BACKUPS) {
        BackupsRoute(onBack = { navController.popBackStack() })
    }
    // MSGR-5.6-ANDROID: "Back to privacy" pops back to the Privacy screen, like the system Back.
    composable(MsgrRoutes.SETTINGS_BLOCKED) {
        BlockedUsersRoute(onBack = { navController.popBackStack() })
    }
    // "Back to privacy" pops back to the Privacy screen, like the system Back.
    composable(MsgrRoutes.SETTINGS_DEFAULT_TIMER) {
        DefaultTimerRoute(onBack = { navController.popBackStack() })
    }
    // "Back to privacy" pops back to the Privacy screen, like the system Back.
    composable(MsgrRoutes.SETTINGS_USERNAME) {
        UsernameRoute(onBack = { navController.popBackStack() })
    }
    // "Back to settings" pops back to the Settings tab, like the system Back.
    composable(MsgrRoutes.SETTINGS_PROFILE) {
        ProfileRoute(onBack = { navController.popBackStack() })
    }
}
