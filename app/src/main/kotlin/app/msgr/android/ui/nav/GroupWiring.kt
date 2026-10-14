package app.msgr.android.ui.nav

import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.R
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.group.CreateGroupRoute
import app.msgr.android.ui.group.GroupInfoRoute
import app.msgr.android.ui.group.GroupTimerRoute
import app.msgr.android.ui.group.PendingJoin
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.core.groups.GroupOutcome

// Shell pieces added by MSGR-6.2-ANDROID: New group, Group info and its timer, and joining by invite link.

/** New group, Group info and the group timer, registered inside [MsgrShell]'s NavHost. */
internal fun NavGraphBuilder.groupDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CREATE_GROUP) {
        CreateGroupRoute(
            onBack = { navController.popBackStack() },
            onCreated = { groupId ->
                navController.popBackStack()
                navController.openConversation(groupId)
            },
        )
    }
    // "Back to chats" returns to the group's conversation, like the system Back; leaving returns to the chat list.
    composable(MsgrRoutes.GROUP_INFO) { entry ->
        val id = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty()
        GroupInfoRoute(
            groupId = id,
            onBack = { navController.popBackStack() },
            onLeft = { navController.navigateToTab(TopLevelTab.Chats) },
            onOpenTimer = { navController.openGroup(MsgrRoutes.GROUP_TIMER, id) },
        )
    }
    composable(MsgrRoutes.GROUP_TIMER) { entry ->
        GroupTimerRoute(
            groupId = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty(),
            onBack = { navController.popBackStack() },
        )
    }
}

/** Opens [route] (a group route with the conversation argument) for group [groupId]. */
internal fun NavHostController.openGroup(
    route: String,
    groupId: String,
) {
    navigate(route.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(groupId)))
}

/**
 * Joins the invite link MainActivity received ([PendingJoin]) once the shell is on screen: POST /groups/join/{linkId}
 * through the messaging runtime, then the group's conversation opens — pending approval or not. A failed join says
 * "That invite link did not work".
 */
@Composable
internal fun GroupJoinEffects(navController: NavHostController) {
    val context = LocalContext.current.applicationContext
    val linkId by PendingJoin.linkId.collectAsState()
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(linkId) {
        val id = linkId ?: return@LaunchedEffect
        val outcome =
            Messaging.guarded("group_join_failed") { Messaging.get(context)?.groups?.joinByLink(id) }
        PendingJoin.consume(id)
        if (outcome is GroupOutcome.Joined) navController.openConversation(outcome.groupId) else failed = true
    }
    if (failed) {
        AlertDialog(
            onDismissRequest = { failed = false },
            text = { Text(stringResource(R.string.group_join_failed)) },
            confirmButton = { TextButton(onClick = { failed = false }) { Text(stringResource(R.string.group_close)) } },
            containerColor = MsgrColors.surface,
        )
    }
}
