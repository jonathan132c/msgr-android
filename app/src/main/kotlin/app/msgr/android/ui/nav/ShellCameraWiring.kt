package app.msgr.android.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraRoute
import app.msgr.android.ui.chatlist.ChatListRoute
import app.msgr.core.camera.CameraDestination
import app.msgr.core.stories.StoryComposeTab

/**
 * The camera and its review (MSGR-31.3-ANDROID, the review replaced by MSGR-31.19-ANDROID's review and send),
 * registered inside [MsgrShell]'s NavHost; both full screen. There is ONE camera route (MSGR-31.21-ANDROID): the chat
 * list, a conversation and Stories all open it and say which in the `destination` argument ([CameraDestination]), which
 * the review carries on so a conversation's Send goes straight to it. Close (or a swipe down) pops the camera back to
 * whoever opened it; a capture opens its review; the review's Retake returns to the camera, and a Discard or a send
 * leaves the camera for the screen that opened it (the review pops the camera inclusive). The review screen deletes
 * the capture either way. A destination token that does not parse is refused loudly: it is logged
 * (`camera_destination_invalid`, the event name only) and the camera closes — it never falls back to the chat list.
 *
 * MSGR-31.13-ANDROID: a scanned username link opens the contact's profile with its conversation beneath it, so the
 * profile's Message (which pops back to the conversation, MSGR-18.1) lands in the chat; a group joined from a scanned
 * invite opens its conversation. Either way the camera is left.
 */
internal fun NavGraphBuilder.cameraDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CAMERA, arguments = cameraArguments) { entry ->
        val destination = entry.cameraDestination()
        if (destination == null) {
            RefuseCameraDestination { navController.popBackStack() }
        } else {
            CameraRoute(
                lifecycleOwner = entry,
                onClose = { navController.popBackStack() },
                onCaptured = { id -> navController.navigate(cameraReviewRoute(id, destination)) },
                onOpenContact = { id ->
                    navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true)
                    navController.openConversation(id)
                    navController.openContactProfile(id)
                },
                onOpenConversation = { id ->
                    navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true)
                    navController.openConversation(id)
                },
                onPickPhoto = if (destination.picksIntoStoryComposer) storyComposerHandOff(navController) else null,
            )
        }
    }
    composable(MsgrRoutes.CAMERA_REVIEW, arguments = cameraArguments) { entry ->
        val destination = entry.cameraDestination()
        if (destination == null) {
            RefuseCameraDestination { navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true) }
        } else {
            CameraReviewRoute(
                captureId = entry.arguments?.getString(MsgrRoutes.CAPTURE_ARG).orEmpty(),
                destination = destination,
                // Retake: back to the camera, the capture discarded without asking.
                onRetake = { navController.popBackStack() },
                // Discard (after its question) and a send that is on its way both leave the camera for its opener.
                onDiscarded = { navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true) },
                onSent = { navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true) },
            )
        }
    }
}

/**
 * The Stories camera's photo picker button (MSGR-31.11-ANDROID): the story composer's own route (its picker opens at
 * once) REPLACES the camera, so the composer's Close and Post both land back on the Stories tab with no camera left
 * bound. No new route: the New story screen's Photo tab (MSGR-23.8-ANDROID), which opens its picker at once.
 */
private fun storyComposerHandOff(navController: NavHostController): () -> Unit = {
    navController.navigate(storyComposeRoute(StoryComposeTab.Photo)) {
        popUpTo(MsgrRoutes.CAMERA) { inclusive = true }
        launchSingleTop = true
    }
}

/** The one `destination` argument both camera routes declare; absent means the chat list's camera. */
private val cameraArguments =
    listOf(
        navArgument(CameraDestination.ARG) {
            type = NavType.StringType
            defaultValue = CameraDestination.ChatList.token
        },
    )

/** The destination this entry was opened with; null when its token does not parse. */
private fun NavBackStackEntry.cameraDestination(): CameraDestination? {
    val token = arguments?.getString(CameraDestination.ARG)
    return CameraDestination.parse(token)
}

/** An unreadable destination: logged once as an event name (never the token), then [leave]. Nothing is drawn. */
@Composable
private fun RefuseCameraDestination(leave: () -> Unit) {
    LaunchedEffect(Unit) {
        MsgrLogger.warn(CAMERA_LOG_TAG, "camera_destination_invalid")
        leave()
    }
}

private const val CAMERA_LOG_TAG = "msgr.camera"

/** The camera's route for [destination]: `chats/camera?destination=<token>`, the token encoded. */
internal fun cameraRoute(destination: CameraDestination): String {
    val path = MsgrRoutes.CAMERA.substringBefore('?')
    return path + "?${CameraDestination.ARG}=" + Uri.encode(destination.token)
}

/** The review's route for capture [captureId]: the same destination travels on from the camera. */
internal fun cameraReviewRoute(
    captureId: String,
    destination: CameraDestination,
): String {
    val pattern = MsgrRoutes.CAMERA_REVIEW.substringBefore('?')
    val path = pattern.replace("{${MsgrRoutes.CAPTURE_ARG}}", Uri.encode(captureId))
    return path + "?${CameraDestination.ARG}=" + Uri.encode(destination.token)
}

/**
 * The Chats tab (moved out of [MsgrShell] when MSGR-31.3-ANDROID gave it a fifth destination, the camera):
 * conversation, message requests, Chat folders and the camera, plus the open folder menu's dismiss for the shell.
 */
internal fun NavGraphBuilder.chatListDestination(
    navController: NavHostController,
    onFolderMenuChange: ((() -> Unit)?) -> Unit,
) {
    composable(MsgrRoutes.CHATS) {
        ChatListRoute(
            onOpenConversation = { id -> navController.openConversation(id) },
            onOpenRequests = { navController.navigate(MsgrRoutes.MESSAGE_REQUESTS) },
            onEditFolders = { navController.navigate(MsgrRoutes.CHAT_FOLDERS) { launchSingleTop = true } },
            onFolderMenuChange = onFolderMenuChange,
            // One copy of the camera, however fast the button is tapped.
            onOpenCamera = {
                navController.navigate(cameraRoute(CameraDestination.ChatList)) { launchSingleTop = true }
            },
            onOpenPhotos = {
                navController.navigate(storyComposeRoute(StoryComposeTab.Photo)) { launchSingleTop = true }
            },
        )
    }
}
