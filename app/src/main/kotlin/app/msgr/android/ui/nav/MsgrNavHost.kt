package app.msgr.android.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography

/** Route strings for every destination; later tickets fill the stubs without touching [MsgrNavHost]. */
object MsgrRoutes {
    const val CHATS = "chats"
    const val CALLS = "calls"
    const val STORIES = "stories"
    const val SETTINGS = "settings"

    /** A single conversation (stub until the conversation screen lands). */
    const val CONVERSATION = "chats/{conversationId}"
    const val CONVERSATION_ARG = "conversationId"

    /** Settings → Privacy (stub until the privacy screen lands). */
    const val SETTINGS_PRIVACY = "settings/privacy"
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

/** App shell: the bottom tab bar from the Main artboard around a NavHost of the four tabs and their stubs. */
@Composable
fun MsgrNavHost(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    Scaffold(
        containerColor = MsgrColors.background,
        contentColor = MsgrColors.text,
        bottomBar = {
            MsgrTabBar(
                currentDestination = backStackEntry?.destination,
                onSelect = { tab -> navController.navigateToTab(tab) },
            )
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = MsgrRoutes.CHATS,
            modifier = Modifier.padding(innerPadding),
        ) {
            TopLevelTab.entries.forEach { tab ->
                composable(tab.route) { TabTitleScreen(tab.label) }
            }
            // Stubs: registered now so deep links and later screens have a home; each renders nothing yet.
            composable(MsgrRoutes.CONVERSATION) { StubScreen() }
            composable(MsgrRoutes.SETTINGS_PRIVACY) { StubScreen() }
        }
    }
}

@Composable
private fun MsgrTabBar(
    currentDestination: NavDestination?,
    onSelect: (TopLevelTab) -> Unit,
) {
    Column {
        HorizontalDivider(thickness = MsgrDimens.tabBarBorder, color = MsgrColors.surface2)
        NavigationBar(
            containerColor = MsgrColors.background,
            contentColor = MsgrColors.muted,
        ) {
            TopLevelTab.entries.forEach { tab ->
                val selected = currentDestination.isIn(tab)
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(tab) },
                    icon = { Icon(imageVector = tab.icon, contentDescription = null) },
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

/** A top-level tab's placeholder screen: only its title, in the canvas header position and style. */
@Composable
private fun TabTitleScreen(title: String) {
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
    }
}

@Composable
private fun StubScreen() {
    Box(modifier = Modifier.fillMaxSize())
}

/** True when this destination is [tab] itself or one of its nested routes (e.g. chats/{conversationId}). */
private fun NavDestination?.isIn(tab: TopLevelTab): Boolean {
    val route = this?.route ?: return false
    return route == tab.route || route.startsWith("${tab.route}/")
}

private fun NavHostController.navigateToTab(tab: TopLevelTab) {
    navigate(tab.route) {
        // Standard bottom-nav behavior: one copy of each tab, its back stack saved and restored on reselect.
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
