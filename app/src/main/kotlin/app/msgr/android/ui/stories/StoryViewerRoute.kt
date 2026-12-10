package app.msgr.android.ui.stories

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import app.msgr.android.BuildConfig
import app.msgr.android.R
import app.msgr.android.attachments.StoryVideoEvents
import app.msgr.android.attachments.StoryVideoPlayer
import app.msgr.android.attachments.StoryVideoState
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.StoryMediaRuntime
import app.msgr.android.net.MsgrBlobs
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.android.ui.theme.StoryViewerDimens
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.attachments.PointerDownload
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.registration.HttpTransport
import app.msgr.core.stories.StoryIdentity
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryPlayback
import app.msgr.core.stories.StorySelection
import app.msgr.core.stories.StoryViewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Full-screen production destination. The only viewed-state write is StoryViewer.shown -> StoryDao.markViewed. */
@Composable
@Suppress("LongParameterList", "InjectDispatcher") // Route seams; build the immutable session on Default, not Compose.
fun StoryViewerRoute(
    rowId: String,
    lifecycle: Lifecycle,
    onClose: () -> Unit,
    onGoToChat: (String) -> Unit,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
    openDb: suspend (Context) -> MsgrDb? = ::openStoriesDb,
    http: HttpTransport = MsgrHttp,
    blobs: BlobTransport = MsgrBlobs(),
    sends: StoryReplySends = StoryReplySends.Production,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val loaded by produceState<ViewerLoad?>(null, context, rowId) {
        value = Messaging.guarded("story_viewer_open_failed") {
            val db = openDb(context) ?: return@guarded ViewerLoad(null, null)
            val (stories, rows) = withContext(MsgrDb.dispatcher) {
                db.stories.all() to db.conversations.conversations.first()
            }
            val self = withContext(Dispatchers.IO) { DeviceCredentialStore.get(context).load()?.aci }
            val own = self == rowId
            val session = stories.filter { if (own) it.authorAci == self else it.authorAci != self }
            val now = clock()
            withContext(Dispatchers.Default) {
                val selfTitle = self?.takeIf { own }?.let { it to context.getString(R.string.stories_my_story) }
                val sections = storySections(session, rows, now, selfTitle)
                ViewerLoad(db, StoryViewer(sections, session, rowId, now), own)
            }
        } ?: ViewerLoad(null, null)
    }
    val ready = loaded
    val viewer = ready?.viewer
    val db = ready?.db
    // MSGR-23.5-ANDROID: under enableEdgeToEdge nothing resizes for the keyboard, so the viewer pads for the IME too —
    // a focused reply field and its React buttons sit above the keyboard (the larger of the two insets per side).
    val viewport = modifier.storyViewerViewport(
        WindowInsets.navigationBars.union(WindowInsets.ime),
        StoryViewerDimens.colors.background,
    )
    if (viewer != null && db != null) {
        OpenStoryViewer(
            viewer,
            db,
            lifecycle,
            clock,
            onClose,
            onGoToChat,
            viewport,
            ViewerIo(http, blobs, sends, ready.ownStory),
        )
    } else {
        Box(viewport)
        BackHandler(onBack = onClose)
        LaunchedEffect(ready) { if (ready != null) onClose() }
    }
}

/** Session state and side effects stay in the route; Screen only renders and reports controls. */
@Suppress("LongMethod", "LongParameterList") // Cohesive session wiring; media/clock/gestures render in separate files.
@Composable
private fun OpenStoryViewer(
    viewer: StoryViewer,
    db: MsgrDb,
    lifecycle: Lifecycle,
    clock: () -> Long,
    onClose: () -> Unit,
    onGoToChat: (String) -> Unit,
    modifier: Modifier,
    io: ViewerIo,
) {
    val context = LocalContext.current.applicationContext
    // One store per open viewer: StoryVideoPlayer keys its player on it, so it must not change per recomposition.
    val store = remember(context) { StoryMediaRuntime.store(context) }
    val scope = rememberCoroutineScope()
    var selection by remember(viewer) { mutableStateOf(viewer.selection) }
    var end by remember(viewer) { mutableStateOf(viewer.end) }
    var exiting by remember(viewer) { mutableStateOf(false) }
    var paused by remember(viewer) { mutableStateOf(false) }
    var held by remember(viewer) { mutableStateOf(false) }
    var modal by remember(viewer) { mutableStateOf(false) }
    // MSGR-23.5-ANDROID: the reply bar — its focus holds the story like a long press.
    val replyBar = remember(viewer) { StoryReplyBarState() }
    val active = rememberViewerActive(lifecycle)
    val motion = rememberMotionEnabled()
    val identity = selection?.identity
    fun sync() {
        selection = viewer.selection
        end = viewer.end
    }
    val close = {
        if (!exiting) {
            exiting = true
            viewer.dismiss()
            sync()
            onClose()
        }
    }
    BackHandler(onBack = close)
    DisposableEffect(viewer) { onDispose { viewer.dismiss() } }
    LaunchedEffect(end) {
        if (end != null && !exiting) {
            exiting = true
            onClose()
        }
    }
    ObserveStoryViewer(viewer, db, identity, clock, ::sync)
    var media by rememberViewerMedia(selection, db, clock, io.http, io.blobs)
    val running = viewerRunning(active, stoppedBy = listOf(paused, held, modal, replyBar.focused, exiting))
    val videoState = StoryVideoState(active && !exiting, running, motion)
    val playback = rememberViewerPlayback(viewer, clock, media, videoState, ::sync)
    val current = selection ?: return
    // Progress is written every frame; it is observed here and in the bars' draw scope only, never in composition.
    val progress = remember(playback) { { playback.progress } }
    // Review round 2: a draft typed for one story is dropped when the viewer moves to another.
    LaunchedEffect(current.identity) { replyBar.showing(current.identity) }
    LaunchedEffect(playback, current.identity) {
        if (BuildConfig.DEBUG) {
            snapshotFlow { StoryViewerFrame(current.identity, playback.progress, held, paused, playback.started) }
                .collect(StoryViewerProbe::frame)
        }
    }
    val actions = StoryViewerActions(
        onPrevious = {
            viewer.previous()
            sync()
        },
        onNext = {
            viewer.next()
            sync()
        },
        onPause = { paused = !paused },
        onHold = { held = it },
        onClose = close,
        onGoToChat = {
            val owner = current.row.owner
            // Main.immediate: the navigation that follows must run on the main thread.
            scope.launch(Dispatchers.Main.immediate) {
                val rows = db.conversations.conversations.first()
                val id = storyConversationId(owner, rows)
                if (id == null) {
                    close()
                } else if (!exiting) {
                    exiting = true
                    viewer.dismiss()
                    sync()
                    onGoToChat(id)
                }
            }
        },
        onMenu = { modal = it },
        reply = if (io.ownStory) null else replyBar.actions(scope, context, io.sends) { current.identity },
    )
    // MSGR-11.187-ANDROID: the draft is read in the reply field only; read here, each keystroke recomposed the viewer.
    val reply = if (io.ownStory) null else StoryReplyUi(rememberStoryAuthorFirstName(current, db)) { replyBar.draft }
    StoryViewerScreen(
        StoryViewerUi(current, clock(), progress, paused, reply),
        actions,
        modifier,
        media,
    ) { videoModifier ->
        StoryVideoPlayer(
            current.story,
            store,
            videoState,
            StoryVideoEvents(
                onReady = {},
                onProgress = { playback.videoProgress = it },
                onEnded = {
                    viewer.next()
                    sync()
                },
                onFailed = { media = StoryViewerMedia.Failed },
            ),
            videoModifier,
        )
    }
}

@Composable
private fun ObserveStoryViewer(
    viewer: StoryViewer,
    db: MsgrDb,
    identity: StoryIdentity?,
    clock: () -> Long,
    onSync: () -> Unit,
) {
    LaunchedEffect(viewer, db) {
        db.stories.observe.combine(db.privacy.stories) { stories, enabled -> stories to enabled }
            .collect { (stories, on) ->
                if (on) viewer.update(stories, clock()) else viewer.dismiss()
                onSync()
            }
    }
    LaunchedEffect(identity) {
        if (identity != null) {
            Messaging.guarded("story_viewed_failed") {
                withContext(MsgrDb.dispatcher) { StoryViewer.shown(db.stories, identity) }
            }
        }
    }
}

/**
 * MSGR-23.5-ANDROID: the reply field's first name, read ONCE per story shown — for a group story's author the
 * conversations table and, with no direct conversation, the author's contact title — never a live subscription.
 * MSGR-11.187-ANDROID: the state is keyed per story, so each story starts from its own placeholder (never the previous
 * author's name, even when its read fails), and a person's story reads nothing ([storyReplyAuthorName]).
 */
@Composable
private fun rememberStoryAuthorFirstName(
    current: StorySelection,
    db: MsgrDb,
): String {
    val name = remember(current.identity) { mutableStateOf(storyAuthorFirstName(current, emptyList())) }
    LaunchedEffect(current.identity) {
        name.value = storyReplyAuthorName(
            current,
            rows = { db.conversations.conversations.first() },
            contactTitle = { aci -> db.profiles.contactAsync(aci)?.title },
        )
    }
    return name.value
}

@Composable
private fun rememberViewerMedia(
    selection: StorySelection?,
    db: MsgrDb,
    clock: () -> Long,
    http: HttpTransport,
    blobs: BlobTransport,
): MutableState<StoryViewerMedia> {
    val context = LocalContext.current.applicationContext
    val identity = selection?.identity
    val story = selection?.story
    val media = remember(identity) { mutableStateOf<StoryViewerMedia>(StoryViewerMedia.Loading) }
    LaunchedEffect(identity) {
        if (story?.attachment != null) {
            media.value = Messaging.guarded("story_media_load_failed") {
                loadViewerMedia(context, db, story, clock, http, blobs)
            } ?: StoryViewerMedia.Failed
        }
    }
    return media
}

@Composable
private fun rememberViewerPlayback(
    viewer: StoryViewer,
    clock: () -> Long,
    media: StoryViewerMedia,
    state: StoryVideoState,
    onSync: () -> Unit,
): ViewerPlayback {
    val selection = viewer.selection
    val identity = selection?.identity
    val playback = remember(identity) { ViewerPlayback() }
    val timed = selection?.story?.text != null || media is StoryViewerMedia.Photo || media == StoryViewerMedia.Failed
    val untilExpiry = { (viewer.selection?.story?.expiresAt ?: Long.MAX_VALUE) - clock() }
    StoryViewerClock(identity to timed, state.running && state.motionEnabled, untilExpiry) { delta ->
        val previous = viewer.selection?.identity
        viewer.expire(clock())
        onSync()
        if (previous == viewer.selection?.identity && identity == previous) {
            if (playback.timer.advance(delta, state.running && timed, state.motionEnabled)) {
                viewer.next()
                onSync()
            }
            if (media == StoryViewerMedia.Video && state.motionEnabled) {
                // A paused player still settles its audio position for a few ms; the bar stays where pause left it.
                if (state.running) playback.progress = playback.videoProgress
            } else {
                playback.progress = playback.timer.progress(state.motionEnabled)
            }
            playback.started = true
        }
    }
    return playback
}

private class ViewerPlayback {
    val timer = StoryPlayback()
    var progress by mutableFloatStateOf(0f)
    var videoProgress by mutableFloatStateOf(0f)
    var started by mutableStateOf(false)
}

/**
 * Playback runs while the viewer is [active] and nothing stops it: the manual pause, a hold, an open menu or dialog, a
 * focused reply field (MSGR-23.5-ANDROID) or the exit.
 */
private fun viewerRunning(
    active: Boolean,
    stoppedBy: List<Boolean>,
): Boolean = active && stoppedBy.none { it }

/** Resolve owner IDs, which are not direct conversation IDs; group authors need not own their group's row. */
internal fun storyConversationId(owner: StoryOwner, rows: List<ConversationRow>): String? = when (owner) {
    is StoryOwner.Person -> rows.firstOrNull {
        it.kind == ConversationKind.Direct && it.peerAci == owner.aci
    }?.id
    is StoryOwner.Group -> rows.firstOrNull {
        it.kind == ConversationKind.Group && it.id == owner.groupId
    }?.id
}

// Decode on IO; production transports are injectable for integrity tests.
@Suppress("InjectDispatcher", "LongParameterList")
private suspend fun loadViewerMedia(
    context: Context,
    db: MsgrDb,
    story: app.msgr.core.stories.StoredStory,
    clock: () -> Long,
    http: HttpTransport,
    blobs: BlobTransport,
): StoryViewerMedia {
    if (StoryMediaRuntime.load(context, db, story, clock, http, blobs) != PointerDownload.Ready) {
        return StoryViewerMedia.Failed
    }
    return if (story.attachment?.contentType?.startsWith("video/") == true) {
        StoryViewerMedia.Video
    } else {
        withContext(Dispatchers.IO) {
            StoryMediaRuntime.photo(StoryMediaRuntime.store(context), story)
                ?.asImageBitmap()?.let(StoryViewerMedia::Photo)
                ?: StoryViewerMedia.Failed
        }
    }
}

private class ViewerLoad(val db: MsgrDb?, val viewer: StoryViewer?, val ownStory: Boolean = false)

/** The open viewer's outside world: media transports and (MSGR-23.5-ANDROID) the reply bar's sends. */
private class ViewerIo(
    val http: HttpTransport,
    val blobs: BlobTransport,
    val sends: StoryReplySends,
    val ownStory: Boolean,
)
