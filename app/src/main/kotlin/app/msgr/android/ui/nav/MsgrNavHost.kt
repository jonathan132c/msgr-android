package app.msgr.android.ui.nav

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.CredentialState
import app.msgr.android.keys.PreKeySync
import app.msgr.android.log.MsgrLogger
import app.msgr.android.push.PushSync
import app.msgr.android.registration.RegistrationDependencies
import app.msgr.android.registration.RegistrationFlowState
import app.msgr.android.registration.RegistrationStep
import app.msgr.android.registration.defaultRegistrationDependencies
import app.msgr.android.ui.chatlist.MessageRequestsRoute
import app.msgr.android.ui.chatlist.NewMessageFab
import app.msgr.android.ui.notify.InAppBannerHost
import app.msgr.android.ui.onboarding.OnboardingGate
import app.msgr.android.ui.privacy.AppLockGate
import app.msgr.android.ui.registration.CodeScreen
import app.msgr.android.ui.registration.PhoneScreen
import app.msgr.android.ui.registration.RegistrationLockScreen
import app.msgr.android.ui.registration.SecureWindowWhen
import app.msgr.android.ui.restore.RestoreRoute
import app.msgr.android.ui.share.ShareEffects
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.TabPressShape
import app.msgr.android.ui.theme.pressRaised
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Destinations drawn without the tab bar: a conversation, its contact profile (MSGR-18.1-ANDROID), its safety-number
 * screen and its Timer screen, the group
 * screens (MSGR-6.2-ANDROID: New group, Group info and the group's timer), the link-a-device scanner / confirm flow
 * (MSGR-7.2-ANDROID), a call (MSGR-8.2-ANDROID), and Chat folders (MSGR-3.14-ANDROID: the Folders artboard has no tab
 * bar), the story viewer (MSGR-23.11-ANDROID), and the camera and its review (MSGR-31.3-ANDROID).
 */
internal val FULL_SCREEN_ROUTES =
    setOf(
        MsgrRoutes.CAMERA,
        MsgrRoutes.CAMERA_REVIEW,
        MsgrRoutes.CHAT_FOLDERS,
        MsgrRoutes.CONVERSATION,
        MsgrRoutes.CONTACT_PROFILE,
        MsgrRoutes.SAFETY_NUMBER,
        MsgrRoutes.TIMER,
        MsgrRoutes.CREATE_GROUP,
        MsgrRoutes.GROUP_INFO,
        MsgrRoutes.GROUP_TIMER,
        MsgrRoutes.ADD_MEMBERS,
        MsgrRoutes.SETTINGS_LINK_DEVICE,
        MsgrRoutes.CALL,
        MsgrRoutes.STORY_VIEWER,
        MsgrRoutes.STORY_COMPOSE,
        MsgrRoutes.STORY_CAPTURE,
    )

/** Full-screen routes that draw under the system bars and pad for them themselves (no Scaffold insets). */
private val EDGE_TO_EDGE_ROUTES =
    setOf(
        MsgrRoutes.CALL,
        MsgrRoutes.STORY_VIEWER,
        MsgrRoutes.STORY_COMPOSE,
        MsgrRoutes.STORY_CAPTURE,
        MsgrRoutes.CAMERA,
        MsgrRoutes.CAMERA_REVIEW,
    )

/** Route strings for every destination; later tickets fill the stubs without touching [MsgrNavHost]. */
object MsgrRoutes {
    const val CHATS = "chats"
    const val CALLS = "calls"
    const val STORIES = "stories"
    const val STORY_VIEWER = "stories/view/{rowId}"

    /** New story (MSGR-23.8-ANDROID): `?tab=` is text, photo or video; an absent one is text. */
    const val STORY_COMPOSE = "stories/compose?tab={tab}"
    const val STORY_COMPOSE_TAB_ARG = "tab"
    const val STORY_CAPTURE = "stories/compose/{storyCapture}"
    const val STORY_CAPTURE_ARG = "storyCapture"
    const val STORY_ROW_ARG = "rowId"
    const val SETTINGS = "settings"

    /** A single conversation (MSGR-3.6-ANDROID's ConversationRoute). */
    const val CONVERSATION = "chats/{conversationId}"
    const val CONVERSATION_ARG = "conversationId"

    /**
     * The contact profile of a direct conversation's peer (MSGR-18.1-ANDROID), opened from the conversation header's
     * avatar and name block.
     */
    const val CONTACT_PROFILE = "chats/{conversationId}/contact"

    /**
     * "Verify safety number" for a conversation's peer (MSGR-2.6-ANDROID), opened from the contact profile's row
     * (MSGR-18.1-ANDROID) and from the changed-identity banner's link.
     */
    const val SAFETY_NUMBER = "chats/{conversationId}/safety-number"

    /** "Disappearing messages" for a conversation (MSGR-5.2-ANDROID), opened from the header's timer subtitle. */
    const val TIMER = "chats/{conversationId}/timer"

    /** New group (MSGR-6.2-ANDROID), from the New-message sheet; under "chats/" so the Chats tab stays selected. */
    const val CREATE_GROUP = "chats/new-group"

    /** Group info for a group conversation (MSGR-6.2-ANDROID), opened from its header; the id is the group id. */
    const val GROUP_INFO = "chats/{conversationId}/group"

    /** A group's disappearing-message timer (MSGR-6.2-ANDROID), from Group info; the value lives in the group state. */
    const val GROUP_TIMER = "chats/{conversationId}/group/timer"

    /** Add members (MSGR-6.4-ANDROID), from Group info's Members header; the id is the group id. */
    const val ADD_MEMBERS = "chats/{conversationId}/group/add"

    /** The call screen (MSGR-8.2-ANDROID): the conversation header's call buttons and call notifications open it. */
    const val CALL = "call"

    /**
     * THE camera route (MSGR-31.3-ANDROID); under "chats/" so Chats stays selected. MSGR-31.21-ANDROID: the chat list,
     * a conversation and Stories all open it, saying which in its `destination` query argument (a
     * `CameraDestination` token; the builders are [cameraRoute] / [cameraReviewRoute]).
     */
    const val CAMERA = "chats/camera?destination={destination}"

    /** The camera's review (MSGR-31.19-ANDROID) for one capture in the encrypted capture cache, same destination. */
    const val CAMERA_REVIEW = "chats/camera/review/{captureId}?destination={destination}"
    const val CAPTURE_ARG = "captureId"

    /** The message-request list the chat list's request banner opens (MSGR-5.6-ANDROID). */
    const val MESSAGE_REQUESTS = "chats/requests"

    /** Chat folders (MSGR-3.14-ANDROID), from the chip row's "Edit folders"; full screen like the artboard. */
    const val CHAT_FOLDERS = "chats/folders"

    /**
     * Settings → Privacy (MSGR-3.8-ANDROID), opened from the Settings tab's "Privacy" row. Nested under "settings/" so
     * the Settings tab stays selected while it shows.
     */
    const val SETTINGS_PRIVACY = "settings/privacy"

    /** Settings → Privacy → Username (MSGR-3.9-ANDROID); also under "settings/" so the Settings tab stays selected. */
    const val SETTINGS_USERNAME = "settings/privacy/username"

    /** Settings → Privacy → Blocked users (MSGR-5.6-ANDROID); under "settings/" so the Settings tab stays selected. */
    const val SETTINGS_BLOCKED = "settings/privacy/blocked"

    /** Settings → Privacy → Default timer for new chats (MSGR-5.2-ANDROID): the Timer screen over default_timer_s. */
    const val SETTINGS_DEFAULT_TIMER = "settings/privacy/default-timer"

    /** Settings → Privacy → Secure backups (MSGR-9.2-ANDROID); under "settings/" so the Settings tab stays selected. */
    const val SETTINGS_BACKUPS = "settings/privacy/backups"

    /** Settings → Privacy → Linked devices (MSGR-7.2-ANDROID); under "settings/" so the Settings tab stays selected. */
    const val SETTINGS_LINKED_DEVICES = "settings/privacy/linked-devices"

    /** Linked devices → "Link a device": the scanner, then the FLAG_SECURE confirm screen (MSGR-7.2-ANDROID). */
    const val SETTINGS_LINK_DEVICE = "settings/privacy/linked-devices/link"

    /** Settings → Profile (MSGR-2.8-ANDROID): name, about and photo. */
    const val SETTINGS_PROFILE = "settings/profile"

    /** Settings → Appearance (MSGR-25.2-ANDROID): System / Light / Dark; under "settings/" like Profile. */
    const val SETTINGS_APPEARANCE = "settings/appearance"

    /** Find contacts (MSGR-2.8-ANDROID), from the New-message sheet; under "chats/" so the Chats tab stays selected. */
    const val FIND_CONTACTS = "chats/find-contacts"

    /** Registration (MSGR-3.2): phone number → SMS code → registration-lock PIN (only on a 423). */
    const val REGISTER_PHONE = "register/phone"
    const val REGISTER_CODE = "register/code"
    const val REGISTER_LOCK = "register/lock"

    /**
     * The "Restore from backup" offer right after registration succeeds (MSGR-9.2-ANDROID): a restore lands in msgr.db
     * before the shell — and so the chat list — composes. Under "register/", outside the tab shell.
     */
    const val REGISTER_RESTORE = "register/restore"

    /** The four-tab chat shell; reachable only with a stored device credential. */
    const val SHELL = "shell"
}

/** The four top-level tabs of the Main artboard's bottom bar, in display order. */
internal enum class TopLevelTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Chats(MsgrRoutes.CHATS, "Chats", TabIcons.chats),
    Calls(MsgrRoutes.CALLS, "Calls", TabIcons.calls),
    Stories(MsgrRoutes.STORIES, "Stories", TabIcons.stories),
    Settings(MsgrRoutes.SETTINGS, "Settings", TabIcons.settings),
}

/**
 * Root navigation. The registration screens sit OUTSIDE the tab shell (no bottom bar while registering), and the
 * start destination is decided once per composition: the chat shell when a device credential exists, the phone
 * screen otherwise. Completing registration replaces the whole back stack with the restore offer (MSGR-9.2-ANDROID)
 * and that with the shell, so Back cannot return to a registration screen. The shell destination starts with the
 * onboarding gate (MSGR-3.17-ANDROID): with no username and onboarding not yet finished it shows onboarding first.
 */
@Composable
fun MsgrNavHost(
    registration: RegistrationDependencies = rememberDefaultRegistrationDependencies(),
    navController: NavHostController = rememberNavController(),
) {
    val start = remember { if (registration.isRegistered()) MsgrRoutes.SHELL else MsgrRoutes.REGISTER_PHONE }
    val flow =
        rememberSaveable(saver = RegistrationFlowState.saver(registration)) { RegistrationFlowState(registration) }
    val scope = rememberCoroutineScope()
    val act: (suspend () -> RegistrationStep) -> Unit = { action ->
        scope.launch(Dispatchers.Main.immediate) { navController.goTo(action()) }
    }
    // MSGR-3.7-ANDROID: the server refused the credential (401 on the socket upgrade) — leave whatever is on screen for
    // the re-register screen, with nothing to go Back to.
    val invalidated by CredentialState.invalidated.collectAsState()
    LaunchedEffect(invalidated) {
        if (invalidated && navController.currentDestination?.route?.startsWith(REGISTER_PREFIX) != true) {
            navController.navigate(MsgrRoutes.REGISTER_PHONE) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    NavHost(navController = navController, startDestination = start) {
        composable(MsgrRoutes.REGISTER_PHONE) {
            PhoneScreen(state = flow, onSubmit = { number, iso -> act { flow.submitPhone(number, iso) } })
        }
        composable(MsgrRoutes.REGISTER_CODE) {
            CodeScreen(
                state = flow,
                onVerify = { code -> act { flow.submitCode(code) } },
                onResend = { act { flow.resendCode() } },
            )
        }
        composable(MsgrRoutes.REGISTER_LOCK) {
            RegistrationLockScreen(state = flow, onSubmit = { pin -> act { flow.submitPin(pin) } })
        }
        composable(MsgrRoutes.REGISTER_RESTORE) {
            RestoreRoute(
                onDone = {
                    navController.navigate(MsgrRoutes.SHELL) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(MsgrRoutes.SHELL) {
            // Hoisted above the app-lock gate so the shell's back stack survives a lock: while locked the gate
            // composes the lock view INSTEAD of the shell, and the shell comes back exactly where it was.
            val shellNav = rememberNavController()
            OpenProtocolDatabase()
            // MSGR-3.17-ANDROID: an account with no username that has not finished onboarding gets the onboarding flow
            // INSTEAD of the shell (inside the app lock, after msgr.db's settings opened); everyone else the shell.
            // MSGR-19.1-ANDROID: the in-app message banner, once, above the whole shell and inside the app lock — the
            // gate composes the lock view INSTEAD of this content, so the banner never draws over the lock screen.
            AppLockGate {
                Box(modifier = Modifier.fillMaxSize()) {
                    OnboardingGate { MsgrShell(shellNav) }
                    InAppBannerHost(shellNav)
                }
            }
        }
    }
}

/**
 * Opens msgr.db in the background once the device is registered (MSGR-3.3-ANDROID), which moves the identity key
 * pair out of the preferences into the encrypted protocol store, then publishes this device's pre-keys
 * (MSGR-3.4-ANDROID: the initial upload right after registration; a no-op refresh when it ran within the hour), then
 * registers the FCM token (MSGR-3.7-ANDROID). A failure is logged as an event, not shown: the next open or foreground
 * retries.
 */
@Composable
private fun OpenProtocolDatabase() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        try {
            MsgrDb.warm(context)
            // After warm: the upload signs with the identity read from key_meta. Never throws; logs its failures.
            PreKeySync.sync(context)
            // MSGR-3.7-ANDROID: register the FCM token right after registration too. Never throws; logs its failures.
            PushSync.syncCurrent(context)
        } catch (e: CancellationException) {
            throw e
        } catch (
            // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            MsgrLogger.error(DB_LOG_TAG, "db_open_failed", e)
        }
    }
}

private const val DB_LOG_TAG = "msgr.db"

/** Every registration route starts with this ("register/phone", "register/code", "register/lock"). */
private const val REGISTER_PREFIX = "register/"

@Composable
private fun rememberDefaultRegistrationDependencies(): RegistrationDependencies {
    val context = LocalContext.current.applicationContext
    return remember(context) { defaultRegistrationDependencies(context) }
}

private fun NavHostController.goTo(step: RegistrationStep) {
    when (step) {
        RegistrationStep.Stay -> Unit
        RegistrationStep.Phone -> popBackStack(MsgrRoutes.REGISTER_PHONE, inclusive = false)
        // Already on the screen (e.g. a wrong PIN answers Lock on the lock screen): stay, so its typed state survives.
        RegistrationStep.Code ->
            if (currentDestination?.route != MsgrRoutes.REGISTER_CODE) {
                navigate(MsgrRoutes.REGISTER_CODE) { launchSingleTop = true }
            }
        RegistrationStep.Lock ->
            if (currentDestination?.route != MsgrRoutes.REGISTER_LOCK) {
                navigate(MsgrRoutes.REGISTER_LOCK) { launchSingleTop = true }
            }
        // MSGR-9.2-ANDROID: registration succeeded — offer the restore before the chat list exists.
        RegistrationStep.Done ->
            navigate(MsgrRoutes.REGISTER_RESTORE) {
                popUpTo(graph.id) { inclusive = true }
                launchSingleTop = true
            }
    }
}

/**
 * The chat shell: the bottom tab bar from the Main artboard around a NavHost of the four tabs (Stories, dropped from
 * the bar while Privacy's Stories switch is off, MSGR-23.2-ANDROID; Calls the call history, MSGR-8.7-ANDROID), the
 * "New message" FAB above the bar on the Chats tab, Settings → Privacy, the return-to-call banner on top while a call
 * rings or lasts (MSGR-8.7-ANDROID), and FLAG_SECURE on every shell screen whenever the block_screenshots setting is
 * on (read live from msgr.db, MSGR-3.8-ANDROID).
 */
@Composable
fun MsgrShell(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    SecureWindowWhen(secure = rememberBlockScreenshots())
    var composing by rememberSaveable { mutableStateOf(false) }
    // MSGR-11.53-ANDROID: the chat list's open folder menu (its dismiss), so it stays modal past the screen's edge.
    var folderMenuDismiss by remember { mutableStateOf<(() -> Unit)?>(null) }
    // MSGR-23.2-ANDROID: Privacy's Stories switch, followed live — off drops the tab and leaves it if it is open.
    // MSGR-11.154-ANDROID: null until msgr.db has answered, so neither bar is drawn before the stored value.
    val tabs = rememberShellTabs()
    StoriesOffEffect(navController, backStackEntry?.destination, tabs)
    Scaffold(
        containerColor = MsgrColors.background,
        contentColor = MsgrColors.text,
        // Call, story viewer and camera backgrounds draw edge to edge and handle system bars themselves. Applying
        // Scaffold's insets as well would stop their background short and pad the navigation bar twice.
        contentWindowInsets =
        if (backStackEntry?.destination?.route in EDGE_TO_EDGE_ROUTES) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        // MSGR-8.7-ANDROID: while a call rings or lasts, every shell screen but the call itself offers a way back.
        topBar = { ReturnToCallBanner(route = backStackEntry?.destination?.route) },
        bottomBar = { ShellTabBar(navController, backStackEntry?.destination, folderMenuDismiss, tabs) },
        floatingActionButton = {
            // Not composed under an open folder menu: the screen's scrim already dims its place.
            if (backStackEntry?.destination?.route == MsgrRoutes.CHATS && folderMenuDismiss == null) {
                NewMessageFab(onClick = { composing = true })
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = MsgrRoutes.CHATS,
            modifier = Modifier.padding(innerPadding),
        ) {
            chatListDestination(navController, onFolderMenuChange = { dismiss -> folderMenuDismiss = dismiss })
            chatFoldersDestinations(navController)
            cameraDestinations(navController)
            // MSGR-23.2-ANDROID: the Stories tab (New / Viewed over msgr.db's stories table).
            storiesDestinations(navController)
            // MSGR-8.7-ANDROID: the Calls tab's history.
            callsDestinations(navController)
            settingsDestinations(navController)
            contactsDestinations(navController)
            conversationDestinations(navController)
            groupDestinations(navController)
            callDestinations(navController)
            // MSGR-5.6-ANDROID: the requests behind the banner; each opens its conversation (Accept / Block / Report).
            composable(MsgrRoutes.MESSAGE_REQUESTS) {
                MessageRequestsRoute(onOpenConversation = { id -> navController.openConversation(id) })
            }
        }
    }
    if (composing) NewConversation(navController, onClose = { composing = false })
    NotificationEffects(navController)
    GroupJoinEffects(navController)
    // MSGR-28.3-ANDROID: content from another app's share sheet asks which conversation it goes to.
    // MSGR-28.2-ANDROID: a direct-share tap opens its chat at launch, once the NavHost has installed the graph.
    ShareEffects(
        onOpenConversation = { id -> navController.openConversation(id) },
        navigationReady = { navController.currentBackStackEntryFlow.first() },
    )
    CallLaunchEffect(navController)
}

/** The tab bar; null [tabs] (MSGR-11.154-ANDROID: Stories not read yet) draws its chrome at full height, no items. */
@Composable
internal fun MsgrTabBar(
    currentDestination: NavDestination?,
    onSelect: (TopLevelTab) -> Unit,
    tabs: List<TopLevelTab>? = TopLevelTab.entries,
) {
    Column(modifier = Modifier.testTag(ShellTags.TAB_BAR)) {
        HorizontalDivider(thickness = MsgrDimens.tabBarBorder, color = MsgrColors.surface2)
        NavigationBar(
            containerColor = MsgrColors.background,
            contentColor = MsgrColors.muted,
        ) {
            tabs?.forEach { tab ->
                val selected = currentDestination.isIn(tab)
                // MSGR-27.2-ANDROID: Material's ripple is off, so the tab's press is the raised fill in Material's
                // indicator pill around its icon, driven by the item's own interaction source.
                val interactions = remember { MutableInteractionSource() }
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(tab) },
                    interactionSource = interactions,
                    icon = {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            modifier = Modifier.pressRaised(TabPressShape, interactions = interactions),
                        )
                    },
                    label = {
                        Text(
                            text = tab.label,
                            style = MsgrTypography.tabLabel,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    colors =
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = MsgrColors.accent,
                        selectedTextColor = MsgrColors.accent,
                        unselectedIconColor = MsgrColors.muted,
                        unselectedTextColor = MsgrColors.muted,
                        // The canvas marks the active tab by color alone — no Material pill.
                        indicatorColor = Color.Transparent,
                    ),
                )
            }
        }
    }
}

/** A top-level tab's screen: its title, in the canvas header position and style, then any [content] rows. */
@Composable
internal fun TabTitleScreen(
    title: String,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(MsgrDimens.headerHeight)
                .padding(horizontal = MsgrDimens.screenHorizontalPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = title,
                style = MsgrTypography.display,
                color = MsgrColors.text,
                modifier = Modifier.semantics { heading() },
            )
        }
        content()
    }
}

/** True when this destination is [tab] itself or one of its nested routes (e.g. chats/{conversationId}). */
internal fun NavDestination?.isIn(tab: TopLevelTab): Boolean {
    val route = this?.route ?: return false
    return route == tab.route || route.startsWith("${tab.route}/")
}

internal fun NavHostController.navigateToTab(tab: TopLevelTab) {
    navigate(tab.route) {
        // Standard bottom-nav behavior: one copy of each tab, its back stack saved and restored on reselect.
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
