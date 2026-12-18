package app.msgr.android.ui.stories

import android.net.Uri
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.android.ui.camera.CameraReviewVideo
import app.msgr.android.ui.conversation.rememberMotionEnabled

/**
 * The Video tab's preview (MSGR-23.8-ANDROID): the picked clip plays MUTED in a loop (volume 0, REPEAT_MODE_ONE) over
 * its own content Uri — no copy of it is written — and is released when the screen leaves composition. A captured clip
 * plays through the camera review's decrypting source. With the system's animations off it stays on its first frame.
 */
@Composable
@androidx.annotation.OptIn(UnstableApi::class)
internal fun StoryComposeVideo(
    input: StoryMediaInput,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.story_compose_video_description)
    Box(modifier.semantics { contentDescription = description }.testTag(StoryComposeTags.VIDEO_PREVIEW)) {
        when (input) {
            is StoryMediaInput.Library -> LibraryClip(input.uri)
            is StoryMediaInput.Capture -> {
                val store = CaptureStore(LocalContext.current.applicationContext)
                CameraReviewVideo(input.id, store)
            }
        }
    }
}

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
private fun LibraryClip(uri: Uri) {
    val context = LocalContext.current
    val motion = rememberMotionEnabled()
    val player =
        remember(uri) {
            ExoPlayer.Builder(context).build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
            }
        }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    StoryComposeVideoProbe.event("playing=$isPlaying", player)
                }

                override fun onRenderedFirstFrame() {
                    StoryComposeVideoProbe.event("frame", player)
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
            StoryComposeVideoProbe.event("released", player)
        }
    }
    SideEffect { player.playWhenReady = motion }
    AndroidView(
        modifier = Modifier,
        factory = {
            PlayerView(it).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                this.player = player
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        },
        update = { it.player = player },
    )
}

/** One observation of the preview's player, for the instrumented proof that it is muted and loops. */
internal data class StoryComposeVideoSample(
    val event: String,
    val volume: Float,
    val repeatMode: Int,
    val isPlaying: Boolean,
)

/**
 * Test-only observation of the preview player: [onSample] is null in production and a release build never calls it even
 * if set (the CameraSendVideoProbe pattern). No control over the player is exposed.
 */
internal object StoryComposeVideoProbe {
    var onSample: ((StoryComposeVideoSample) -> Unit)? = null

    fun event(
        name: String,
        player: Player,
    ) {
        if (BuildConfig.DEBUG) {
            onSample?.invoke(StoryComposeVideoSample(name, player.volume, player.repeatMode, player.isPlaying))
        }
    }
}
