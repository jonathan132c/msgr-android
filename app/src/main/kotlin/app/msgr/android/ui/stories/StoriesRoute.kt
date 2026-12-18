package app.msgr.android.ui.stories

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import app.msgr.android.R
import app.msgr.android.attachments.storyVideoThumbnail
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.messaging.StoryMediaRuntime
import app.msgr.android.profile.rememberScreenshotFlags
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.storiesHorizontalPadding
import app.msgr.android.ui.theme.storiesInkBlue
import app.msgr.android.ui.theme.storiesInkPurple
import app.msgr.android.ui.theme.storiesRaised
import app.msgr.android.ui.theme.storiesTintBlue
import app.msgr.android.ui.theme.storiesTintGreen
import app.msgr.android.ui.theme.storiesTintOrange
import app.msgr.android.ui.theme.storiesTintPurple
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupRecord
import app.msgr.core.profile.ContactTitle
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryFormat
import app.msgr.core.stories.StoryOwner
import app.msgr.core.stories.StoryRow
import app.msgr.core.stories.StorySections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlin.math.absoluteValue

/**
 * The Stories tab (MSGR-23.2-ANDROID): [StoriesScreen] over msgr.db's stories table, re-read on every write, with
 * each person titled by their direct conversation's stored title (ProfileDao retitles it, so a nickname or a new
 * profile name follows) and each group by its conversation's title (the group's name). Opening the tab deletes every
 * story already past its 24 h ([StoryExpiryRunner.expireNow]) before the first rows draw, and starts the timer that
 * deletes the next one when it is due; the sections are cut again at [clock] every minute, so a story that expires
 * while the tab is open never renders. [clock] and [openDb] are test seams (the pinned clock of the instrumented test).
 */
@Composable
fun StoriesRoute(
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
    openDb: suspend (Context) -> MsgrDb? = ::openStoriesDb,
    actions: StoriesActions = StoriesActions(),
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val context = LocalContext.current.applicationContext
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<Load>(initialValue = Load.Opening, context, attempt) {
        value = Load.Opening
        val db = openDb(context)
        if (db == null) {
            value = Load.Failed
            return@produceState
        }
        // The tab opened: what is already expired goes before the first frame of rows, then the timer runs.
        StoryExpiryRunner.expireNow(context)
        StoryExpiryRunner.start(context)
        val self = db.profiles.selfProfileAsync()?.name.orEmpty()
        val aci = withContext(io) { DeviceCredentialStore.get(context).load()?.aci }
        value = Load.Open(db, ChatListFormat.initials(self), aci)
    }
    when (val state = load) {
        Load.Opening -> StoriesScreen(ui = null, modifier = modifier)
        Load.Failed -> StoriesFailed(modifier) { attempt += 1 }
        is Load.Open -> OpenStories(state, clock, modifier, actions, io)
    }
}

@Composable
private fun OpenStories(
    open: Load.Open,
    clock: () -> Long,
    modifier: Modifier,
    actions: StoriesActions,
    io: CoroutineDispatcher,
) {
    val source by remember(open) {
        open.db.stories.observe.combine(open.db.conversations.conversations) { stories, rows -> stories to rows }
    }.collectAsState(initial = null)
    // Re-cut the sections every minute: ages move on, and an expired story leaves at its time.
    val now by produceState(initialValue = clock(), clock) {
        while (true) {
            delay(MINUTE_MS)
            value = clock()
        }
    }
    val palette = MsgrColors.current
    val context = LocalContext.current.applicationContext
    val owned = source?.first.orEmpty().filter { it.authorAci == open.selfAci && it.expiresAt > now }
    val newest = owned.maxByOrNull { it.timestamp }
    val thumbnail by produceState<ImageBitmap?>(null, newest) {
        value = newest?.let { ownStoryPreview(context, it, io) }
    }
    // MSGR-33.6-ANDROID: a person's row carries the warning dot while their stored flag is true; a group story never.
    val screenshotFlags = rememberScreenshotFlags()
    val ui = source?.let { (stories, rows) ->
        val others = stories.filterNot { it.authorAci == open.selfAci }
        storiesUi(others, rows, now, open.selfInitials, palette, screenshotFlags)
            .copy(ownStoryCount = owned.size, ownStoryThumbnail = thumbnail)
    }
    StoriesScreen(ui = ui, modifier = modifier, actions = myStoryActions(owned.isNotEmpty(), open.selfAci, actions))
}

/**
 * The My story card's taps (MSGR-23.18-ANDROID). The card keeps [StoriesActions.onMyStory], the composer, in every
 * state. While an own story is active ([hasActiveStory]) and this account is known ([selfAci]), the avatar alone gets
 * [StoriesActions.onOpenMyStory], which opens the viewer on this account's own row; otherwise it is null.
 */
internal fun myStoryActions(
    hasActiveStory: Boolean,
    selfAci: String?,
    actions: StoriesActions,
): StoriesActions {
    val onOpen = actions.onOpen
    val openOwn: (() -> Unit)? =
        if (hasActiveStory && selfAci != null && onOpen != null) {
            { onOpen(selfAci) }
        } else {
            null
        }
    return actions.copy(onOpenMyStory = openOwn)
}

private suspend fun ownStoryPreview(
    context: Context,
    story: StoredStory,
    io: CoroutineDispatcher,
): ImageBitmap? = withContext(io) {
    Messaging.guarded("own_story_preview_failed") {
        val store = StoryMediaRuntime.store(context)
        if (store.exists(story)) {
            val bitmap = if (story.attachment?.contentType?.startsWith("video/") == true) {
                storyVideoThumbnail(store, story)
            } else {
                StoryMediaRuntime.photo(store, story)
            }
            bitmap?.asImageBitmap()
        } else {
            null
        }
    }
}

/**
 * [stories] as the tab's rows at [now]: :core's StoryFormat sections, each person titled by their direct conversation
 * (else "Unknown"), each group by its conversation (else "Group"); the meta and label are the artboard's. Avatar
 * tints come from [palette], the active theme's (MSGR-25.3-ANDROID). A person's row (never a group's) carries the
 * warning dot when its key is in [screenshotsAllowed] (MSGR-33.6-ANDROID).
 */
// detekt LongParameterList: the stories, the conversations, the clock, the account, the theme and the flags.
@Suppress("LongParameterList")
internal fun storiesUi(
    stories: List<StoredStory>,
    rows: List<ConversationRow>,
    now: Long,
    selfInitials: String,
    palette: MsgrPalette,
    screenshotsAllowed: Set<String> = emptySet(),
): StoriesUi {
    val sections = storySections(stories, rows, now)
    fun ui(row: StoryRow): StoryRowUi {
        val key =
            when (val owner = row.owner) {
                is StoryOwner.Person -> owner.aci
                is StoryOwner.Group -> owner.groupId
            }
        val (tint, ink) = storyAvatarPalette(row.owner, palette)
        return StoryRowUi(
            key = key,
            title = row.title,
            initials = row.initials,
            meta = StoryFormat.meta(row, now),
            label = StoryFormat.label(row, now),
            tint = tint,
            ink = ink,
            screenshotsAllowed = row.owner is StoryOwner.Person && key in screenshotsAllowed,
        )
    }
    return StoriesUi(selfInitials, sections.fresh.map(::ui), sections.viewed.map(::ui))
}

/** Shared tab/viewer entry snapshot: titles, grouping and traversal order come from the same rule. */
internal fun storySections(
    stories: List<StoredStory>,
    rows: List<ConversationRow>,
    now: Long,
    selfTitle: Pair<String, String>? = null,
): StorySections {
    val people = rows.filter { it.kind == ConversationKind.Direct }.associateBy { it.peerAci }
    val groups = rows.filter { it.kind == ConversationKind.Group }.associateBy { it.id }
    return StoryFormat.sections(
        stories,
        now,
        personTitle = { aci ->
            if (selfTitle != null && aci == selfTitle.first) {
                selfTitle.second
            } else {
                people[aci]?.title?.takeIf { it.isNotBlank() } ?: ContactTitle.UNKNOWN
            }
        },
        groupTitle = { id -> groups[id]?.title?.takeIf { it.isNotBlank() } ?: GroupRecord.UNTITLED },
    )
}

/**
 * An avatar's tint and ink: a group's is the group tile's orange; a person's one of the artboard's pairs, stable. The
 * viewer's header avatar uses the same pair (MSGR-11.184-ANDROID), so an owner looks alike in the tab and the viewer.
 */
internal fun storyAvatarPalette(
    owner: StoryOwner,
    palette: MsgrPalette,
): Pair<Color, Color> = when (owner) {
    is StoryOwner.Group -> palette.storiesTintOrange to palette.warn
    is StoryOwner.Person -> personPalette(owner.aci, palette)
}

private fun personPalette(
    key: String,
    palette: MsgrPalette,
): Pair<Color, Color> {
    val pairs =
        listOf(
            palette.storiesTintGreen to palette.accent,
            palette.storiesTintPurple to palette.storiesInkPurple,
            palette.storiesTintBlue to palette.storiesInkBlue,
            palette.storiesRaised to palette.text,
        )
    return pairs[key.hashCode().absoluteValue % pairs.size]
}

/** msgr.db could not be opened: a muted line and a 44 dp "Try again" that opens it again. */
@Composable
private fun StoriesFailed(
    modifier: Modifier,
    onRetry: () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = MsgrDimens.storiesHorizontalPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.stories_failed),
            style = MsgrTypography.body,
            color = MsgrColors.muted,
            modifier = Modifier.testTag(StoriesTags.FAILED),
        )
        Text(
            text = stringResource(R.string.stories_retry),
            style = MsgrTypography.bodyStrong,
            color = MsgrColors.accent,
            modifier =
            Modifier
                .heightIn(min = MinTouchTarget)
                .clickable(role = Role.Button, onClick = onRetry)
                .testTag(StoriesTags.RETRY),
        )
    }
}

/** Where the route's open of msgr.db stands. */
private sealed interface Load {
    data object Opening : Load

    data object Failed : Load

    class Open(
        val db: MsgrDb,
        val selfInitials: String,
        val selfAci: String?,
    ) : Load
}

internal suspend fun openStoriesDb(context: Context): MsgrDb? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "stories_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.stories"
private const val MINUTE_MS = 60_000L
