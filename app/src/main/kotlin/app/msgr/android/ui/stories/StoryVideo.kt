package app.msgr.android.ui.stories

import android.net.Uri
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * A video story (MSGR-23.11-ANDROID): Media3 ExoPlayer over the decrypted bytes held in memory (a ByteArrayDataSource
 * — no plaintext file, no network), with sound, fit-centre at the video's own aspect ratio. Plays while [playing];
 * reports the video's duration once the player knows it ([onDuration]), which is how long the story's bar fills.
 * Released when it leaves the composition.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun StoryVideo(
    bytes: ByteArray,
    playing: Boolean,
    onDuration: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val player =
        remember(bytes) {
            ExoPlayer.Builder(context).build().apply {
                val source = DataSource.Factory { ByteArrayDataSource(bytes) }
                setMediaSource(ProgressiveMediaSource.Factory(source).createMediaSource(MediaItem.fromUri(Uri.EMPTY)))
                prepare()
            }
        }
    var aspect by remember(player) { mutableFloatStateOf(0f) }
    val reportDuration by rememberUpdatedState(onDuration)
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && player.duration != C.TIME_UNSET) {
                        reportDuration(player.duration)
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.height > 0 && videoSize.width > 0) {
                        aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    }
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        key(player) {
            AndroidView(
                factory = { SurfaceView(it).also(player::setVideoSurfaceView) },
                modifier = if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize(),
            )
        }
    }
}
