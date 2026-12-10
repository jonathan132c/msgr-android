package app.msgr.android.ui.nav

import android.net.Uri
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraRoute
import app.msgr.android.ui.chatlist.ChatListRoute

/**
 * The camera and its review placeholder (MSGR-31.3-ANDROID), registered inside [MsgrShell]'s NavHost; both full screen.
 * Close (or a swipe down) pops the camera back to the chat list; a capture opens its review; the review's Back returns
 * to the camera and its Close leaves the camera too. The review screen deletes the capture either way.
 *
 * MSGR-31.13-ANDROID: a scanned username link opens the contact's profile with its conversation beneath it, so the
 * profile's Message (which pops back to the conversation, MSGR-18.1) lands in the chat; a group joined from a scanned
 * invite opens its conversation. Either way the camera is left.
 */
internal fun NavGraphBuilder.cameraDestinations(navController: NavHostController) {
    composable(MsgrRoutes.CAMERA) { entry ->
        CameraRoute(
            lifecycleOwner = entry,
            onClose = { navController.popBackStack() },
            onCaptured = { id ->
                navController.navigate(MsgrRoutes.CAMERA_REVIEW.replace("{${MsgrRoutes.CAPTURE_ARG}}", Uri.encode(id)))
            },
            onOpenContact = { id ->
                navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true)
                navController.openConversation(id)
                navController.openContactProfile(id)
            },
            onOpenConversation = { id ->
                navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true)
                navController.openConversation(id)
            },
        )
    }
    composable(MsgrRoutes.CAMERA_REVIEW) { entry ->
        CameraReviewRoute(
            captureId = entry.arguments?.getString(MsgrRoutes.CAPTURE_ARG).orEmpty(),
            onBack = { navController.popBackStack() },
            onClose = { navController.popBackStack(MsgrRoutes.CAMERA, inclusive = true) },
            onPostStory = { id ->
                navController.navigate(MsgrRoutes.STORY_CAPTURE.replace("{storyCapture}", Uri.encode(id)))
            },
        )
    }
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
            onOpenCamera = { navController.navigate(MsgrRoutes.CAMERA) { launchSingleTop = true } },
            onOpenPhotos = { navController.navigate(MsgrRoutes.STORY_MEDIA) { launchSingleTop = true } },
        )
    }
}
