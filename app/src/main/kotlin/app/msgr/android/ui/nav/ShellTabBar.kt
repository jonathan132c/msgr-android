package app.msgr.android.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.navigation.NavDestination
import androidx.navigation.NavHostController
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.theme.MsgrColors

/**
 * The shell's tab bar, except on full-screen routes: a conversation is full screen on the artboard (its composer sits
 * where the tab bar would), and so are its safety-number screen and the rest of [FULL_SCREEN_ROUTES]. While the chat
 * list's folder menu is open ([menuDismiss] set) the bar is modal under it (MSGR-11.53-ANDROID). It shows [tabs] —
 * every tab, less Stories while Privacy's Stories switch is off (MSGR-23.2-ANDROID, [visibleTabs]); null while that
 * switch is not read yet, which draws the bar's chrome at its full height with no tab (MSGR-11.154-ANDROID), so neither
 * the four-tab nor the three-tab bar shows before the stored value and the content's padding never changes.
 */
@Composable
internal fun ShellTabBar(
    navController: NavHostController,
    destination: NavDestination?,
    menuDismiss: (() -> Unit)?,
    tabs: List<TopLevelTab>? = TopLevelTab.entries,
) {
    if (destination?.route in FULL_SCREEN_ROUTES) return
    ModalUnderFolderMenu(dismiss = menuDismiss) {
        MsgrTabBar(
            currentDestination = destination,
            onSelect = { tab -> navController.navigateToTab(tab) },
            tabs = tabs,
        )
    }
}

/** The shell's test tags (MSGR-11.154-ANDROID). */
internal object ShellTags {
    /** The tab bar's container (divider + NavigationBar): its measured bounds hold from cold start to settled. */
    const val TAB_BAR = "shell.tabBar"
}

/**
 * [content] (the tab bar) as the chat list's folder menu leaves it (MSGR-11.53-ANDROID): while [dismiss] is set, still
 * laid out (so the list does not jump) but dimmed like the screen's scrim, hidden from accessibility, and a tap on it
 * closes the menu instead of switching tabs.
 */
@Composable
private fun ModalUnderFolderMenu(
    dismiss: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    Box(modifier = if (dismiss != null) Modifier.semantics { hideFromAccessibility() } else Modifier) {
        content()
        if (dismiss != null) {
            Box(
                modifier =
                Modifier
                    .matchParentSize()
                    .background(MsgrColors.menuScrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = dismiss,
                    ).testTag(ChatListTags.SHELL_MENU_SCRIM),
            )
        }
    }
}
