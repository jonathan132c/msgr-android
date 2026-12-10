package app.msgr.android.ui.conversation

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import app.msgr.android.R
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.attachments.StoryPlaintextCursor
import app.msgr.android.attachments.StoryVideoDataSource
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.core.messaging.StoredAttachment

/** Opens the encrypted stream only after Play, and releases it when the row leaves the timeline. */
@Composable
internal fun ConversationVideo(
    messageId: String,
    attachment: StoredAttachment,
    store: EncryptedAttachmentStore,
) {
    var playing by remember(messageId, attachment.index) { mutableStateOf(false) }
    if (playing) {
        ConversationVideoPlayer(messageId, attachment, store)
    } else {
        TextButton(onClick = { playing = true }) {
            Text(stringResource(R.string.conversation_play_video))
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun ConversationVideoPlayer(
    messageId: String,
    attachment: StoredAttachment,
    store: EncryptedAttachmentStore,
) {
    val context = LocalContext.current
    val cursor = remember(messageId, attachment.index, store) {
        StoryPlaintextCursor { store.openPlaintext(messageId, attachment.index) }
    }
    val player = remember(cursor, attachment.pointer) {
        val factory = DataSource.Factory { StoryVideoDataSource(cursor, attachment.pointer.size) }
        val item = MediaItem.Builder()
            .setUri(StoryVideoDataSource.URI)
            .setMimeType(attachment.pointer.contentType)
            .build()
        ExoPlayer.Builder(context).build().apply {
            setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(item))
            playWhenReady = true
        }
    }
    var failed by remember(player) { mutableStateOf(false) }
    var fullScreen by remember(player) { mutableStateOf(false) }
    DisposableEffect(player, cursor) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                fullScreen = false
            }
        }
        player.addListener(listener)
        player.prepare()
        onDispose {
            player.release()
            cursor.close()
        }
    }
    when {
        failed -> Text(stringResource(R.string.conversation_video_unavailable))
        fullScreen -> Dialog(
            onDismissRequest = { fullScreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
        ) {
            VideoSurface(player, Modifier.fillMaxSize().testTag("conversation.video.full_screen"))
        }
        else -> Box(Modifier.width(MsgrDimens.bubbleMaxWidth).aspectRatio(VIDEO_ASPECT_RATIO)) {
            val surface = Modifier.fillMaxWidth().aspectRatio(VIDEO_ASPECT_RATIO).testTag("conversation.video.inline")
            VideoSurface(player, surface)
            TextButton(onClick = { fullScreen = true }, modifier = Modifier.align(Alignment.TopEnd)) {
                Text(stringResource(R.string.conversation_video_full_screen))
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun VideoSurface(video: Player, modifier: Modifier) {
    AndroidView(
        factory = { PlayerView(it) },
        modifier = modifier,
        onRelease = { it.player = null },
        update = { it.player = video },
    )
}

private const val VIDEO_ASPECT_RATIO = 16f / 9f
