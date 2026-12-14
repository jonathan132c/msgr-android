package app.msgr.android.ui.camera

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.StoryPlaintextCursor
import app.msgr.android.attachments.StoryVideoDataSource
import app.msgr.android.log.MsgrLogger
import app.msgr.android.ui.conversation.rememberMotionEnabled
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The review screen's clip (MSGR-31.19-ANDROID): captured video [captureId] plays MUTED in a loop (volume 0 and
 * REPEAT_MODE_ONE, so it never reaches a natural end), straight from the encrypted capture through the same decrypting
 * data source the story viewer uses — no plaintext file, URI or network. The player is released when the screen leaves
 * composition; with the system's animations off it stays paused on its first frame, like a GIF. A clip that cannot be
 * read shows nothing here and is logged by name.
 */
@Composable
@androidx.annotation.OptIn(UnstableApi::class)
internal fun CameraReviewVideo(
    captureId: String,
    store: CaptureStore,
    modifier: Modifier = Modifier,
    io: CoroutineDispatcher = Dispatchers.IO,
    onSize: (IntSize) -> Unit = {},
) {
    // The data source needs the clip's plaintext length, which EncryptedFile does not keep: one streaming count.
    val size by produceState<Long?>(null, captureId) {
        value =
            withContext(io) {
                try {
                    store.videoSize(captureId)
                } catch (e: IOException) {
                    MsgrLogger.error(LOG_TAG, "capture_video_size_failed", e)
                    null
                }
            }
    }
    val description = stringResource(R.string.camera_review_video)
    // The wrapper carries the description and tag from the first frame; the surface has nothing to say of its own.
    Box(modifier = modifier.semantics { contentDescription = description }.testTag(CameraTags.REVIEW_VIDEO)) {
        size?.let { ReviewPlayer(captureId, store, it, onSize) }
    }
}

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
private fun ReviewPlayer(
    captureId: String,
    store: CaptureStore,
    length: Long,
    onSize: (IntSize) -> Unit,
) {
    val reportSize by rememberUpdatedState(onSize)
    val context = LocalContext.current
    val motion = rememberMotionEnabled()
    val cursor = remember(captureId, length) { StoryPlaintextCursor { store.openVideo(captureId) } }
    val player =
        remember(cursor) {
            ExoPlayer.Builder(context).build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                val factory = DataSource.Factory { StoryVideoDataSource(cursor, length) }
                val item = MediaItem.Builder().setUri(StoryVideoDataSource.URI).setMimeType("video/mp4").build()
                setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(item))
                prepare()
            }
        }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    CameraSendVideoProbe.event("playing=$isPlaying", player)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    CameraSendVideoProbe.event("state=$playbackState", player)
                }

                // The upright frame size (MSGR-31.23-ANDROID): the player applies a clip's rotation hint itself, so the
                // size it reports is already the one shown (a clip coded sideways with a 90 turn reports it turned).
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        reportSize(IntSize(videoSize.width, videoSize.height))
                    }
                }

                override fun onRenderedFirstFrame() {
                    CameraSendVideoProbe.event("frame", player)
                }

                // REPEAT_MODE_ONE restarting the clip at its end: the probe's proof that it loops.
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                        CameraSendVideoProbe.event(CameraVideoSample.LOOP, player)
                    }
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            // After the release: a loader still closing its data source parks into a closed cursor, which closes it.
            cursor.close()
            CameraSendVideoProbe.event("released", player)
        }
    }
    SideEffect { player.playWhenReady = motion }
    AndroidView(
        modifier = Modifier,
        factory = {
            PlayerView(it).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                this.player = player
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        },
        update = { it.player = player },
    )
}

private const val LOG_TAG = "msgr.camera"

/** One observation of the review's player, for the instrumented proof that it is muted and loops. */
internal data class CameraVideoSample(
    val event: String,
    val position: Long,
    val volume: Float,
    val repeatMode: Int,
    val playbackState: Int,
    val isPlaying: Boolean,
) {
    companion object {
        /** The event of the clip restarting itself at its end. */
        const val LOOP = "loop"
    }
}

/**
 * Test-only observation of the review player: [onSample] is null in production and a release build never calls it even
 * if set (the StoryVideoProbe pattern). No control over the player is exposed.
 */
internal object CameraSendVideoProbe {
    var onSample: ((CameraVideoSample) -> Unit)? = null

    fun event(
        name: String,
        player: Player,
    ) {
        if (BuildConfig.DEBUG) {
            onSample?.invoke(
                CameraVideoSample(
                    name,
                    player.currentPosition,
                    player.volume,
                    player.repeatMode,
                    player.playbackState,
                    player.isPlaying,
                ),
            )
        }
    }
}
