package app.msgr.android.ui.nav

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
import kotlinx.coroutines.flow.flowOf

// Shell pieces added by MSGR-23.2-ANDROID: the Stories tab, and the Stories switch's hold on the tab bar.

/** The Stories tab ([StoriesRoute]); its rows open nothing until the viewer (MSGR-23.5-ANDROID) registers a route. */
internal fun NavGraphBuilder.storiesDestinations() {
    composable(MsgrRoutes.STORIES) { StoriesRoute() }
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
