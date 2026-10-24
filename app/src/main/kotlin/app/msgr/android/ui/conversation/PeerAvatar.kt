package app.msgr.android.ui.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.AvatarBitmaps
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The conversation header's picture of [peerAci] (MSGR-2.14-ANDROID), null for a group, before the runtime is up, or
 * while the peer has no decoded avatar (the tile shows initials). Opening the conversation is the profile's refresh
 * trigger: [app.msgr.android.profile.ProfileRuntime.refreshIfStale] fetches it again when it is due, and the picture
 * follows msgr.db's avatar versions, so a refetch that brought a changed picture redraws the header while it is open.
 */
@Composable
internal fun rememberPeerAvatar(
    runtime: MessagingRuntime?,
    peerAci: String?,
    io: CoroutineDispatcher = Dispatchers.IO,
): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(runtime, peerAci) {
        val ready = runtime ?: return@LaunchedEffect
        val peer = peerAci ?: return@LaunchedEffect
        withContext(io) { ready.profiles.refreshIfStale(peer) }
    }
    val avatar by produceState<ImageBitmap?>(initialValue = null, runtime, peerAci) {
        val dao = runtime?.db?.profiles ?: return@produceState
        val peer = peerAci ?: return@produceState
        dao.avatarVersions.map { it[peer] }.distinctUntilChanged().collect { version ->
            value = version?.let { AvatarBitmaps.load(context, mapOf(peer to it), io)[peer] }
        }
    }
    return avatar
}
