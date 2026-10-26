package app.msgr.android.ui.nav

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.ui.chatlist.ChatFoldersRoute

/**
 * Chat folders (MSGR-3.14-ANDROID), registered inside [MsgrShell]'s NavHost: opened from the chip row's "Edit folders";
 * "Back to chats" pops back to the chat list, whose chips re-read the folders table on the way.
 */
internal fun NavGraphBuilder.chatFoldersDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CHAT_FOLDERS) {
        ChatFoldersRoute(onBack = { navController.popBackStack() })
    }
}
