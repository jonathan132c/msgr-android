package app.msgr.android.ui.stories

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.conversation.rememberMotionEnabled
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupRecord
import app.msgr.core.profile.ContactTitle
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The story viewer (MSGR-23.11-ANDROID), route stories/view/{rowId}: [StoryViewerScreen] over msgr.db's stories table,
 * opened at Stories-tab row [rowId] (its first unviewed story, else its first) and walking the tab's order cut at that
 * moment. Always under FLAG_SECURE (SecureWindow, like the conversation screen). Every story it shows is marked viewed
 * LOCALLY through StoryDao.markViewed — the viewer holds no transport, so no receipt or other envelope reaches the
 * author. Time: a frame loop adds frame time to the current story while it plays (none while paused, held, behind an
 * overlay, loading, or with the animator duration scale at 0), and re-reads [clock] so an expired story is skipped and
 * the viewer closes ([onClose]) when nothing is left. "Go to chat" hands [onOpenConversation] the author's direct
 * conversation id, or the group id. [clock], [openDb], [motionEnabled] and [media] are test seams.
 */
// detekt LongParameterList: three navigation inputs plus four defaulted test seams, each replaced by a different test.
@Suppress("LongParameterList")
@Composable
fun StoryViewerRoute(
    rowId: String,
    onClose: () -> Unit,
    onOpenConversation: (id: String) -> Unit,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
    openDb: suspend (Context) -> MsgrDb? = ::openStoriesDb,
    motionEnabled: Boolean = rememberMotionEnabled(),
    media: StoryMediaLoader = ProductionStoryMedia,
) {
    SecureWindow()
    val context = LocalContext.current.applicationContext
    val db by produceState<DbLoad>(DbLoad.Opening, context) {
        val opened = openDb(context)
        // What expired while the tab sat open goes before the first frame; the timer then keeps deleting.
        if (opened != null) StoryExpiryRunner.start(context)
        value = opened?.let { DbLoad.Open(it) } ?: DbLoad.Failed
    }
    when (val load = db) {
        DbLoad.Opening -> StoryViewerScreen(ui = null, modifier = modifier)
        DbLoad.Failed -> LaunchedEffect(Unit) { onClose() }
        is DbLoad.Open -> OpenViewer(load.db, rowId, onClose, onOpenConversation, modifier, clock, motionEnabled, media)
    }
}

// detekt LongParameterList / LongMethod: the route's seams passed through to the one composable that owns the state.
@Suppress("LongParameterList", "LongMethod")
@Composable
private fun OpenViewer(
    db: MsgrDb,
    rowId: String,
    onClose: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier,
    clock: () -> Long,
    motionEnabled: Boolean,
    loader: StoryMediaLoader,
) {
    val context = LocalContext.current.applicationContext
    val source by remember(db) {
        db.stories.observe.combine(db.conversations.conversations) { stories, rows -> stories to rows }
    }.collectAsState(initial = null)
    var now by remember { mutableLongStateOf(clock()) }
    // Equal rows compare equal, so a new now that expires nothing recomposes nothing.
    val rows by remember { derivedStateOf { source?.let { (stories, convs) -> viewerRows(stories, convs, now) } } }
    val session = remember(db) { StoryViewerSession { aci, ts -> markViewed(db, aci, ts) } }
    var state by remember { mutableStateOf(session.state) }
    var opened by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var dialogOpen by remember { mutableStateOf(false) }
    // The menu and the link dialog pause on separate flags: closing one never restarts the story under the other.
    val overlay = menuOpen || dialogOpen
    LaunchedEffect(rows) {
        val current = rows ?: return@LaunchedEffect
        state = if (opened) session.recut(current) else session.open(current, rowId)
        opened = true
    }
    if (opened && state.closed) {
        LaunchedEffect(Unit) { onClose() }
        StoryViewerScreen(ui = null, modifier = modifier)
        return
    }
    val story = rows?.let { StoryViewerRules.current(state, it) }
    val key = story?.let(StoryKey::of)
    val media by produceState<StoryMedia?>(null, key) {
        value = if (story?.attachment == null) null else StoryMedia.Loading
        if (story?.attachment != null) value = loader.load(context, story)
    }
    var videoDuration by remember(key) { mutableStateOf<Long?>(null) }
    val duration = story?.let { durationOf(it, media, videoDuration) }

    ViewerClock(
        session = session,
        clock = clock,
        playable = ViewerTiming(rows, duration, motionEnabled, overlay),
        onNow = { now = it },
        onState = { state = it },
    )

    val current = rows
    if (current == null) {
        StoryViewerScreen(ui = null, modifier = modifier)
        return
    }
    val row = StoryViewerRules.currentRow(state, current)
    StoryViewerScreen(
        ui = viewerUi(state, current, now, media, StoryViewerRules.fill(state, duration, motionEnabled), overlay),
        modifier = modifier,
        menuOpen = menuOpen,
        actions =
        StoryViewerActions(
            onPrevious = { state = session.previous(current) },
            onNext = { state = session.next(current) },
            onHold = { held -> state = session.hold(held) },
            onTogglePause = { state = session.togglePause() },
            onMenu = { open -> menuOpen = open },
            onDialog = { open -> dialogOpen = open },
            onGoToChat = {
                menuOpen = false
                row?.let { conversationFor(it.owner, source?.second.orEmpty()) }?.let(onOpenConversation)
            },
            onClose = { state = session.close() },
            onVideoDuration = { videoDuration = it },
        ),
    )
}

/** What the frame loop needs each frame: the rows, the current story's duration, motion, an open overlay. */
private data class ViewerTiming(
    val rows: List<ViewerRow>?,
    val durationMs: Long?,
    val motionEnabled: Boolean,
    val overlay: Boolean,
)

/**
 * The viewer's one time source: while the story plays, a `withFrameMillis` loop adds each frame's time to it
 * ([StoryViewerSession.tick]) and re-reads [clock]; otherwise it re-reads [clock] every [IDLE_POLL_MS] (so an expired
 * story still leaves), requesting no frames.
 */
@Composable
private fun ViewerClock(
    session: StoryViewerSession,
    clock: () -> Long,
    playable: ViewerTiming,
    onNow: (Long) -> Unit,
    onState: (ViewerState) -> Unit,
) {
    val latest by rememberUpdatedState(playable)
    LaunchedEffect(session) {
        var last = -1L
        while (true) {
            val timing = latest
            if (StoryViewerRules.playing(session.state, timing.motionEnabled) && !timing.overlay) {
                withFrameMillis { frame ->
                    val dt = if (last < 0) 0L else frame - last
                    last = frame
                    onNow(clock())
                    val rows = latest.rows
                    if (rows != null) onState(session.tick(rows, dt, latest.durationMs, latest.motionEnabled))
                }
            } else {
                last = -1L
                delay(IDLE_POLL_MS)
                onNow(clock())
            }
        }
    }
}

/** What the screen draws for [state] over [rows] at [now], or null while there is no current story. */
// detekt LongParameterList: the route's six independent inputs to one pure mapping. ReturnCount: three guard clauses.
@Suppress("LongParameterList", "ReturnCount")
private fun viewerUi(
    state: ViewerState,
    rows: List<ViewerRow>,
    now: Long,
    media: StoryMedia?,
    fill: Float,
    overlay: Boolean,
): StoryViewerUi? {
    val story = StoryViewerRules.current(state, rows) ?: return null
    val row = StoryViewerRules.currentRow(state, rows) ?: return null
    val (index, count) = StoryViewerRules.position(state, rows) ?: return null
    return StoryViewerUi(
        title = row.title,
        initials = ChatListFormat.initials(row.title),
        age = StoryFormat.age(story.timestamp, now),
        index = index,
        count = count,
        text = story.text,
        media = media,
        isVideo = StoryViewerRules.isVideo(story),
        caption = story.caption,
        linkUrl = story.linkUrl,
        fill = fill,
        paused = state.pausedByButton,
        videoPlaying = !state.pausedByButton && !state.held && !overlay,
    )
}

/** The rows at [now], each person titled by their direct conversation, each group by its conversation. */
internal fun viewerRows(
    stories: List<StoredStory>,
    conversations: List<ConversationRow>,
    now: Long,
): List<ViewerRow> {
    val people = conversations.filter { it.kind == ConversationKind.Direct }.associateBy { it.peerAci }
    val groups = conversations.filter { it.kind == ConversationKind.Group }.associateBy { it.id }
    return StoryViewerRules.rows(
        stories,
        now,
        personTitle = { aci -> people[aci]?.title?.takeIf { it.isNotBlank() } ?: ContactTitle.UNKNOWN },
        groupTitle = { id -> groups[id]?.title?.takeIf { it.isNotBlank() } ?: GroupRecord.UNTITLED },
    )
}

/** "Go to chat": the author's direct conversation (null when none is stored), or the group's (id = the group id). */
internal fun conversationFor(
    owner: StoryOwner,
    conversations: List<ConversationRow>,
): String? = when (owner) {
    is StoryOwner.Person ->
        conversations.firstOrNull { it.kind == ConversationKind.Direct && it.peerAci == owner.aci }?.id
    is StoryOwner.Group -> owner.groupId
}

/** How long the current story plays, or null while its media is still loading (the timer waits). */
private fun durationOf(
    story: StoredStory,
    media: StoryMedia?,
    videoDuration: Long?,
): Long? {
    if (story.attachment != null && (media == null || media == StoryMedia.Loading)) return null
    return StoryViewerRules.durationMs(story, failed = media == StoryMedia.Failed, videoDurationMs = videoDuration)
}

/**
 * Marks the story viewed in msgr.db on its single writer, on a process scope so a viewer closed right after still
 * records it. LOCAL only: StoryDao's UPDATE, nothing else.
 */
private fun markViewed(
    db: MsgrDb,
    authorAci: String,
    timestamp: Long,
) {
    viewedScope.launch { db.stories.markViewedAsync(authorAci, timestamp) }
}

private val viewedScope = CoroutineScope(SupervisorJob())

/** Where the route's open of msgr.db stands. */
private sealed interface DbLoad {
    data object Opening : DbLoad

    data object Failed : DbLoad

    class Open(
        val db: MsgrDb,
    ) : DbLoad
}

/** While the timer does not run, the clock is still re-read this often so an expired story leaves. */
private const val IDLE_POLL_MS = 250L
