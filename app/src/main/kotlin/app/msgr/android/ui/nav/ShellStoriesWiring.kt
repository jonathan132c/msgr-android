package app.msgr.android.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.navigation.NavDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.ui.stories.StoriesRoute
import app.msgr.android.ui.stories.StoryViewerRoute
import kotlinx.coroutines.flow.flowOf

// Shell pieces added by MSGR-23.2-ANDROID: the Stories tab, and the Stories switch's hold on the tab bar;
// MSGR-23.11-ANDROID adds the story viewer.

/**
 * The Stories tab ([StoriesRoute]) and the story viewer (MSGR-23.11-ANDROID, [StoryViewerRoute] at
 * stories/view/{rowId}, full screen): a row opens the viewer at its key; Close, a swipe down or the last row
 * finishing pops back to the tab, and "Go to chat" opens the conversation.
 */
internal fun NavGraphBuilder.storiesDestinations(navController: NavHostController) {
    composable(MsgrRoutes.STORIES) { StoriesRoute(onOpenRow = { key -> navController.openStoryViewer(key) }) }
    composable(MsgrRoutes.STORY_VIEWER) { entry ->
        StoryViewerRoute(
            rowId = entry.arguments?.getString(MsgrRoutes.STORY_VIEWER_ARG).orEmpty(),
            onClose = {
                if (!navController.popBackStack(MsgrRoutes.STORIES, inclusive = false)) navController.popBackStack()
            },
            onOpenConversation = { id -> navController.openConversation(id) },
        )
    }
}

/** Opens the story viewer at Stories-tab row [rowKey] (a person's aci or a group id). */
internal fun NavHostController.openStoryViewer(rowKey: String) {
    navigate(MsgrRoutes.STORY_VIEWER.replace("{${MsgrRoutes.STORY_VIEWER_ARG}}", Uri.encode(rowKey))) {
        launchSingleTop = true
    }
}

/** The bottom bar's tabs: every one, less Stories while the Stories switch is off. Pure, so the rule tests alone. */
internal fun visibleTabs(storiesOn: Boolean): List<TopLevelTab> = if (storiesOn) {
    TopLevelTab.entries
} else {
    TopLevelTab.entries - TopLevelTab.Stories
}

/**
 * Privacy's Stories switch, read LIVE from msgr.db's settings flow — every write re-emits, so the bar follows a toggle
 * at once (never a first read cached for the process). On while msgr.db opens, the default, so the four-tab bar never
 * flickers on a fresh launch; an unopenable database also reads on.
 */
@Composable
internal fun rememberStoriesOn(): Boolean {
    val settings = rememberPrivacySettings()
    val on by remember(settings) { settings?.stories ?: flowOf(true) }.collectAsState(initial = true)
    return on
}

/** While Stories is not among [tabs], a shell showing the Stories tab moves to Chats: the tab it was on is gone. */
@Composable
internal fun StoriesOffEffect(
    navController: NavHostController,
    destination: NavDestination?,
    tabs: List<TopLevelTab>,
) {
    val onHiddenTab = TopLevelTab.Stories !in tabs && destination.isIn(TopLevelTab.Stories)
    LaunchedEffect(onHiddenTab) {
        if (onHiddenTab) navController.navigateToTab(TopLevelTab.Chats)
    }
}
