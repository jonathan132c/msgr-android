package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

// Shared by the story viewer's instrumented tests (MSGR-23.11-ANDROID).

const val VIEWER_MARA = "00000000-0000-4000-8000-0000000000a1"
const val VIEWER_JONAS = "00000000-0000-4000-8000-0000000000a2"
const val VIEWER_TENANTS = "tenants-union"
const val MARA_SECOND = "First tomatoes of the year. Bring a bag Saturday."

/** Mara's direct conversation and Tenants Union's, seeded through ConversationDao. */
fun seedViewerConversations() = seedConversations(
    ConversationRow(id = "c-mara", kind = ConversationKind.Direct, peerAci = VIEWER_MARA, title = "Mara Okafor"),
    ConversationRow(id = "c-jonas", kind = ConversationKind.Direct, peerAci = VIEWER_JONAS, title = "Jonas Reyes"),
    ConversationRow(id = VIEWER_TENANTS, kind = ConversationKind.Group, title = "Tenants Union"),
)

/**
 * Mara's three text stories two hours apart at [now] (4 h, 2 h and 0 h ago; the middle one is [MARA_SECOND]), the
 * first marked viewed when [firstViewed], all three when [allViewed]; plus Tenants Union's one (posted by Jonas, 1 h ago)
 * when [withGroup]; the middle one carries [secondLink] as its link when given. Seeded through the app's own StoryDao.
 */
fun seedMaraStories(
    now: Long,
    firstViewed: Boolean = true,
    allViewed: Boolean = false,
    withGroup: Boolean = false,
    secondLink: String? = null,
): List<StoredStory> {
    val group = textStory(VIEWER_JONAS, now - HOUR_MS, "Meeting moved to Thursday.", VIEWER_TENANTS)
    val stories =
        listOf(
            textStory(VIEWER_MARA, now - 4 * HOUR_MS, "Seedlings are up."),
            textStory(VIEWER_MARA, now - 2 * HOUR_MS, MARA_SECOND).copy(linkUrl = secondLink),
            textStory(VIEWER_MARA, now, "Plot 14 is ready."),
        ) + listOfNotNull(group.takeIf { withGroup })
    runBlocking {
        withContext(MsgrDb.dispatcher) {
            val dao = MsgrDb.get(targetContext()).stories
            stories.forEach { check(dao.insert(it)) { "seed refused" } }
            stories.take(3).forEachIndexed { index, story ->
                if (allViewed || (firstViewed && index == 0)) dao.markViewed(story.authorAci, story.timestamp)
            }
        }
    }
    return stories
}

/** A text story by [author] at [timestamp] (received then), in the display font on the darkest background. */
fun textStory(
    author: String,
    timestamp: Long,
    body: String,
    group: String? = null,
    receivedAt: Long = timestamp,
) = StoredStory(
    authorAci = author,
    timestamp = timestamp,
    groupId = group,
    text = StoryText(body, "#1C2226", StoryFont.Display),
    caption = if (body == MARA_SECOND) "Community garden, plot 14" else null,
    receivedAt = receivedAt,
)

/** The stored stories' viewed flags, oldest first. */
fun storedViewed(author: String): List<Boolean> = runBlocking {
    withContext(MsgrDb.dispatcher) {
        MsgrDb.get(targetContext()).stories.all()
    }.filter { it.authorAci == author }.sortedBy { it.timestamp }.map { it.viewed }
}

/** The subtitle node reading exactly "<age> · <i> of <n>". */
fun viewerSubtitle(text: String): SemanticsMatcher = hasTestTag(StoryViewerTags.SUBTITLE) and hasText(text)

/** The subtitle's text now. */
fun ComposeTestRule.subtitleText(): String = onAllNodes(hasTestTag(StoryViewerTags.SUBTITLE))
    .fetchSemanticsNodes()
    .firstOrNull()
    ?.config
    ?.getOrNull(SemanticsProperties.Text)
    ?.joinToString { it.text }
    .orEmpty()

/**
 * Waits (bounded, real time) for [matcher] while the compose clock is HELD (autoAdvance off): msgr.db's flow answers
 * off the compose clock, so each poll steps exactly one frame, never more, and stops at the first frame that shows it.
 */
fun ComposeTestRule.awaitHeld(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) {
        mainClock.advanceTimeByFrame()
        onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }
}

/** Waits (bounded, real time) on a held clock, one frame per poll, until no node matches [matcher]. */
fun ComposeTestRule.awaitHeldGone(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) {
        mainClock.advanceTimeByFrame()
        onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
    }
}

/** The current bar's fill: its fill node's measured width over its track's. */
fun ComposeTestRule.currentFill(barIndex: Int): Float {
    val track = onNode(hasTestTag(StoryViewerTags.bar(barIndex))).fetchSemanticsNode().size.width
    val fill = onNode(hasTestTag(StoryViewerTags.BAR_FILL)).fetchSemanticsNode().size.width
    return fill.toFloat() / track
}
