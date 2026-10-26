package app.msgr.android.ui.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
 * The conversation header's picture of [peerAci] (MSGR-2.14-ANDROID), null for a group or while the peer has no
 * decoded avatar (the tile shows initials). Opening the conversation is the profile's refresh trigger:
 * [app.msgr.android.profile.ProfileRuntime.refreshIfStale] fetches it again when it is due, and the picture follows
 * msgr.db's avatar versions, so a refetch that brought a changed picture redraws the header while it is open.
 *
 * Starts from the decoded-avatar cache (MSGR-11.52-ANDROID), like the chat-list row's rememberContactAvatar: a peer
 * whose picture is already decoded shows it from the first frame — even before the runtime is up — instead of
 * flashing initials until the versions flow emits, which then reconciles it to the current version (or to none). The
 * seed is keyed on [peerAci], not read once: ConversationRoute's peer arrives from a flow that starts at null, so a
 * once-only initial value (produceState's) would keep that first null and the cache would never be consulted.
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
    val avatar = remember(peerAci) { mutableStateOf(peerAci?.let { AvatarBitmaps.cache.peekLatest(it) }) }
    LaunchedEffect(runtime, peerAci) {
        val dao = runtime?.db?.profiles ?: return@LaunchedEffect
        val peer = peerAci ?: return@LaunchedEffect
        dao.avatarVersions.map { it[peer] }.distinctUntilChanged().collect { version ->
            avatar.value = version?.let { AvatarBitmaps.load(context, peer, it, io) }
        }
    }
    return avatar.value
}
