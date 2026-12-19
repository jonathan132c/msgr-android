package app.msgr.android.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.stories.StoriesActions
import app.msgr.android.ui.stories.StoriesRoute
import app.msgr.android.ui.stories.StoryComposeRoute
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.core.camera.CameraDestination
import app.msgr.core.stories.StoryComposeTab

// Shell pieces added by MSGR-23.2-ANDROID: the Stories tab, and the Stories switch's hold on the tab bar.

/** The New story route (MSGR-23.8-ANDROID) opened on [tab]. */
internal fun storyComposeRoute(tab: StoryComposeTab): String = "stories/compose?tab=${tab.token}"

/**
 * A posted story closes to the Stories tab: back to it when it is on the stack, else (the chat list's Photos entry)
 * switching to it.
 */
private fun NavHostController.closeToStories() {
    if (!popBackStack(MsgrRoutes.STORIES, inclusive = false)) navigateToTab(TopLevelTab.Stories)
}

/** Stories rows and the always-secure full-screen viewer share the shell's real navigation stack. */
internal fun NavGraphBuilder.storiesDestinations(navController: NavHostController) {
    composable(MsgrRoutes.STORIES) {
        StoriesRoute(
            actions = StoriesActions(
                onNewTextStory = { navController.navigate(storyComposeRoute(StoryComposeTab.Text)) },
                // MSGR-31.11-ANDROID: New photo story opens the one camera route, told it came from Stories (its
                // review starts with My story picked); one camera however fast it is tapped, like the chat list's.
                onNewPhotoStory = {
                    navController.navigate(cameraRoute(CameraDestination.Stories)) { launchSingleTop = true }
                },
                onMyStory = { navController.navigate(storyComposeRoute(StoryComposeTab.Text)) },
                onOpen = { id -> navController.navigate(MsgrRoutes.STORY_VIEWER.replace("{rowId}", Uri.encode(id))) },
            ),
        )
    }
    composable(
        MsgrRoutes.STORY_COMPOSE,
        arguments = listOf(
            navArgument(MsgrRoutes.STORY_COMPOSE_TAB_ARG) {
                type = NavType.StringType
                defaultValue = StoryComposeTab.Text.token
            },
        ),
    ) { entry ->
        val token = entry.arguments?.getString(MsgrRoutes.STORY_COMPOSE_TAB_ARG)
        val tab = StoryComposeTab.parse(token)
        if (tab == null) {
            // An unknown tab token is refused loudly, never defaulted: log its name and leave the screen.
            LaunchedEffect(token) {
                MsgrLogger.warn("msgr.stories", "story_compose_tab_invalid")
                navController.popBackStack()
            }
        } else {
            StoryComposeRoute(
                tab = tab,
                captureId = null,
                onClose = { navController.popBackStack() },
                onPosted = { navController.closeToStories() },
            )
        }
    }
    composable(MsgrRoutes.STORY_CAPTURE) { entry ->
        // The same screen with the capture preloaded into Photo or Video; a post returns to where the camera began.
        StoryComposeRoute(
            tab = StoryComposeTab.Photo,
            captureId = entry.arguments?.getString(MsgrRoutes.STORY_CAPTURE_ARG),
            onClose = { navController.popBackStack() },
            onPosted = { navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true) },
        )
    }
    composable(MsgrRoutes.STORY_VIEWER) { entry ->
        StoryViewerRoute(
            rowId = entry.arguments?.getString(MsgrRoutes.STORY_ROW_ARG).orEmpty(),
            lifecycle = entry.lifecycle,
            onClose = { navController.popBackStack(MsgrRoutes.STORIES, inclusive = false) },
            onGoToChat = { id ->
                navController.popBackStack(MsgrRoutes.STORIES, inclusive = false)
                navController.openConversation(id)
            },
        )
    }
}

/** The bottom bar's tabs: every one, less Stories while the Stories switch is off. Pure, so the rule tests alone. */
internal fun visibleTabs(storiesOn: Boolean): List<TopLevelTab> = if (storiesOn) {
    TopLevelTab.entries
} else {
    TopLevelTab.entries - TopLevelTab.Stories
}

/**
 * The tabs for a Stories switch that may not be read yet (MSGR-11.154-ANDROID): null — no tab list at all — while it
 * is unknown, so neither the four-tab nor the three-tab bar is drawn before msgr.db answers; else [visibleTabs].
 */
internal fun visibleTabs(storiesOn: Boolean?): List<TopLevelTab>? = storiesOn?.let { visibleTabs(it) }

/**
 * Privacy's Stories switch, read LIVE from msgr.db's settings flow — every write re-emits, so the bar follows a toggle
 * at once (never a first read cached for the process). Null until the stored value has actually been read
 * (MSGR-11.154-ANDROID: msgr.db opens off the main thread, and a default of on drew the four-tab bar first for a user
 * who turned Stories off), so the bar never flickers on a fresh launch whichever way the switch is set. An unopenable
 * database reads on, the switch's default.
 */
@Composable
internal fun rememberStoriesOn(): Boolean? {
    val context = LocalContext.current.applicationContext
    val on by produceState<Boolean?>(initialValue = null, context) {
        val settings = openSettings(context)
        if (settings == null) value = true else settings.stories.collect { value = it }
    }
    return on
}

/**
 * The shell's tab list from [rememberStoriesOn] — null while the switch is unread — reported to [StoriesTabsProbe]
 * after every composition that commits it.
 */
@Composable
internal fun rememberShellTabs(): List<TopLevelTab>? {
    val tabs = visibleTabs(storiesOn = rememberStoriesOn())
    SideEffect { StoriesTabsProbe.onTabs?.invoke(tabs) }
    return tabs
}

/**
 * MSGR-11.154-ANDROID test-only seam (null in production): StoriesColdStartTest records every tab list the shell
 * commits from its FIRST composition, since a flash of the wrong bar is transient and a settled-state check cannot see
 * it. Called on the main thread.
 */
internal object StoriesTabsProbe {
    /** Called with the tab list (null: the switch is not read yet) after each committed shell composition. */
    @Volatile
    var onTabs: ((List<TopLevelTab>?) -> Unit)? = null
}

/**
 * While Stories is not among [tabs], a shell showing the Stories tab moves to Chats: the tab it was on is gone. Null
 * [tabs] (the switch not read yet) never moves it.
 */
@Composable
internal fun StoriesOffEffect(
    navController: NavHostController,
    destination: NavDestination?,
    tabs: List<TopLevelTab>?,
) {
    val onHiddenTab = tabs != null && TopLevelTab.Stories !in tabs && destination.isIn(TopLevelTab.Stories)
    LaunchedEffect(onHiddenTab) {
        if (onHiddenTab) navController.navigateToTab(TopLevelTab.Chats)
    }
}
