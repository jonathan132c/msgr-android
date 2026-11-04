package app.msgr.android.ui.nav

import android.net.Uri
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.calls.CallLaunch
import app.msgr.android.calls.CallRequest
import app.msgr.android.ui.contact.ContactProfileRoute

/** Opens the contact profile of conversation [id]'s peer (MSGR-18.1-ANDROID), from its header. */
internal fun NavHostController.openContactProfile(id: String) {
    navigate(MsgrRoutes.CONTACT_PROFILE.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
}

/**
 * The contact profile destination (MSGR-18.1-ANDROID), registered with the conversation's: Back and Message pop back
 * to the conversation; Verify safety number and Disappearing messages open the screens that already exist; Voice and
 * Video request a call through CallLaunch exactly as the conversation header does.
 */
internal fun NavGraphBuilder.contactProfileDestination(navController: NavHostController) {
    composable(MsgrRoutes.CONTACT_PROFILE) { entry ->
        val id = entry.arguments?.getString(MsgrRoutes.CONVERSATION_ARG).orEmpty()
        ContactProfileRoute(
            conversationId = id,
            onBack = { navController.popBackStack() },
            onOpenVerify = { navController.openSafetyNumber(id) },
            onOpenTimer = {
                navController.navigate(MsgrRoutes.TIMER.replace("{${MsgrRoutes.CONVERSATION_ARG}}", Uri.encode(id)))
            },
            onStartCall = { peer, video -> CallLaunch.request(CallRequest.Outgoing(peer, video)) },
        )
    }
}
