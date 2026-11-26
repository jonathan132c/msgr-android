package app.msgr.android.attachments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.msgr.android.BuildConfig
import app.msgr.core.stories.StoredStory

/** Decoder-backed story video with sound; only a natural end can request advancement. */
@Composable
@androidx.annotation.OptIn(UnstableApi::class)
@Suppress("LongMethod") // One remembered player with its prepare/listener/release lifecycle and view binding.
internal fun StoryVideoPlayer(
    story: StoredStory,
    store: EncryptedStoryStore,
    state: StoryVideoState,
    events: StoryVideoEvents,
    modifier: Modifier = Modifier,
) {
    var resumeAt by remember(story.authorAci, story.timestamp) { mutableLongStateOf(0L) }
    // Background/expiry/disposal RELEASE the decoder and audio renderer, without synthesizing STATE_ENDED.
    if (!state.active) return
    val context = LocalContext.current
    val currentEvents by rememberUpdatedState(events)
    val cursor = remember(story.authorAci, story.timestamp, store) { StoryPlaintextCursor(store, story) }
    val player = remember(cursor) {
        ExoPlayer.Builder(context).build().apply {
            volume = 1f
            val size = checkNotNull(story.attachment).size
            val factory = DataSource.Factory { StoryVideoDataSource(cursor, size) }
            val item = MediaItem.Builder()
                .setUri(StoryVideoDataSource.URI)
                .setMimeType(story.attachment?.contentType)
                .build()
            setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(item))
            seekTo(resumeAt)
        }
    }
    var ended by remember(player) { mutableStateOf(false) }
    var advanced by remember(player) { mutableStateOf(false) }
    LaunchedEffect(player, ended, state.running, state.motionEnabled) {
        val automaticAdvance = state.running && state.motionEnabled
        if (ended && !advanced && automaticAdvance) {
            advanced = true
            currentEvents.onEnded()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    currentEvents.onReady()
                    StoryVideoProbe.event("ready", player)
                }
                if (playbackState == Player.STATE_ENDED && !ended) {
                    ended = true
                    StoryVideoProbe.event("ended", player)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                currentEvents.onFailed()
            }

            override fun onRenderedFirstFrame() {
                StoryVideoProbe.event("frame", player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                StoryVideoProbe.event(if (isPlaying) "playing" else "paused", player)
            }
        }
        val analytics = object : AnalyticsListener {
            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime,
                playoutStartSystemTimeMs: Long,
            ) {
                StoryVideoProbe.event("audio", player)
            }
        }
        player.addAnalyticsListener(analytics)
        player.addListener(listener)
        player.prepare()
        onDispose {
            resumeAt = player.currentPosition
            player.removeListener(listener)
            player.removeAnalyticsListener(analytics)
            player.release()
            // After the release: a loader still closing its data source parks into a closed cursor, which closes it.
            cursor.close()
            StoryVideoProbe.event("released", player)
        }
    }
    SideEffect { player.playWhenReady = state.running }
    // Only a running, animating bar reads the position; paused, held, modal or reduced motion requests no frames.
    LaunchedEffect(player, state.running, state.motionEnabled) {
        while (state.running && state.motionEnabled) {
            withFrameNanos { }
            val duration = player.duration
            if (duration != C.TIME_UNSET && duration > 0) {
                currentEvents.onProgress((player.currentPosition.toFloat() / duration).coerceIn(0f, 1f))
            }
        }
    }
    AndroidView(
        modifier = modifier,
        factory = {
            PlayerView(it).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                this.player = player
                // The parent stage supplies the whole description and custom accessibility actions.
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        },
        update = { it.player = player },
    )
}

/** Manual/gesture pause and reduced-motion policy are independent. */
internal data class StoryVideoState(val active: Boolean, val running: Boolean, val motionEnabled: Boolean)

/** Listener signals also provide bounded integration-test synchronization. */
internal data class StoryVideoEvents(
    val onReady: () -> Unit,
    val onProgress: (Float) -> Unit,
    val onEnded: () -> Unit,
    val onFailed: () -> Unit,
)

/** Debug observation only; release builds never call the callback, even if populated. No player control is exposed. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object StoryVideoProbe {
    var onEvent: ((StoryVideoSample) -> Unit)? = null

    fun event(name: String, player: Player) {
        if (BuildConfig.DEBUG) {
            onEvent?.invoke(StoryVideoSample(name, player.currentPosition, player.duration, player.volume))
        }
    }
}

internal data class StoryVideoSample(val event: String, val position: Long, val duration: Long, val volume: Float)
