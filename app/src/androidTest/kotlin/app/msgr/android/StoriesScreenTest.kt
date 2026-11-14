package app.msgr.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.stories.StoriesRoute
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-23.2-ANDROID AC1 + AC6: the production StoriesRoute over msgr.db's stories table on a pinned clock. AC1's
 * fixture is seeded through the app's own StoryDao (Dad's and Priya's stories marked viewed through the store), its
 * people and group titled by their conversations. Asserted: the MEASURED vertical order of the rows and section headers,
 * each row's exact meta, the artboard's label as one node's content description, the screen's named nodes, and the two
 * compose buttons measured at least 44dp in both dimensions (disabled until MSGR-23.8). The empty table shows
 * "No stories yet" and no row. MSGR-23.11-ANDROID: each row is now clickable and reports its key to the viewer.
 */
@RunWith(AndroidJUnit4::class)
class StoriesScreenTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(compose)

    /** The pinned clock: real time at the test's start, so expiry (which reads the same clock) agrees with the seed. */
    private val now = System.currentTimeMillis()

    @Before
    fun pinExpiryClock() {
        StoryExpiryRunner.clock = { now }
    }

    @After
    fun restoreExpiryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    /** The rows the tab asked the viewer to open (MSGR-23.11-ANDROID registered them). */
    private val openedRows = mutableListOf<String>()

    private fun show() = compose.setContent {
        MsgrTheme { StoriesRoute(clock = { now }, onOpenRow = { openedRows += it }) }
    }

    @Test
    fun theSeededStoriesRenderInSectionsNewestFirstWithTheArtboardMetaAndLabel() {
        seedFixture()
        show()
        compose.awaitNode(hasContentDescription("View Mara Okafor’s story, 3 updates · 2 h ago"))

        val expected =
            listOf(
                MARA to ("Mara Okafor" to "3 updates · 2 h ago"),
                TENANTS to ("Tenants Union" to "Group story · 4 h ago"),
                JONAS to ("Jonas Reyes" to "1 update · 7 h ago"),
                DAD to ("Dad" to "1 update · 9 h ago"),
                PRIYA to ("Priya Lal" to "2 updates · 20 h ago"),
            )
        expected.forEach { (key, line) ->
            compose.onNode(hasTestTag(StoriesTags.row(key)) and hasText(line.first) and hasText(line.second))
                .assertExists()
        }
        val tops =
            listOf(StoriesTags.SECTION_NEW) +
                expected.take(3).map { StoriesTags.row(it.first) } +
                StoriesTags.SECTION_VIEWED +
                expected.drop(3).map { StoriesTags.row(it.first) }
        val measured = tops.map { top(it) }
        assertEquals("rows and headers top to bottom: ${tops.zip(measured)}", measured.sorted(), measured)
        assertEquals("every top is distinct: $measured", measured.size, measured.toSet().size)
        // MSGR-23.11-ANDROID flipped this pin on purpose: the viewer registered the rows, so each one is a button that
        // opens the viewer at its own key (23.2 pinned them unclickable until then).
        expected.forEach { (key, _) ->
            compose.onNode(hasTestTag(StoriesTags.row(key)) and hasClick).assertExists()
        }
        compose.onNode(hasTestTag(StoriesTags.row(MARA))).performClick()
        compose.waitForIdle()
        assertEquals("rows opened", listOf(MARA), openedRows)
    }

    @Test
    fun theScreenNodesExistAndBothComposeButtonsAreAtLeast44dpEachWay() {
        seedFixture()
        show()
        compose.awaitNode(hasTestTag(StoriesTags.row(MARA)))

        compose.onNodeWithText("Stories").assertExists()
        compose.onNodeWithText("My story").assertExists()
        compose.onNodeWithText("Tap to add · seen by people in your chats").assertExists()
        compose.onNodeWithText("Stories are end-to-end encrypted and disappear after 24 hours.").assertExists()
        listOf("New text story", "New photo story").forEach { label ->
            compose
                .onNode(hasContentDescription(label))
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(44.dp)
                .assertIsNotEnabled()
        }
        compose.onNode(hasTestTag(StoriesTags.MY_STORY)).assertIsNotEnabled()
        compose.onNode(hasTestTag(StoriesTags.EMPTY)).assertDoesNotExist()
    }

    @Test
    fun anEmptyTableShowsNoStoriesYetAndNoRow() {
        show()
        compose.awaitNode(hasTestTag(StoriesTags.EMPTY) and hasText("No stories yet"))

        val rows = compose.onAllNodes(hasTestTagPrefix("stories.row.")).fetchSemanticsNodes()
        assertTrue("rows on an empty table: ${rows.size}", rows.isEmpty())
        compose.onNodeWithText("My story").assertExists()
    }

    @Test
    fun aStoryPastItsTwentyFourHoursIsDeletedWhenTheTabOpensAndNeverRenders() {
        seedFixture()
        val expired = story(MARA, hoursAgo = 25)
        runBlocking { withContext(MsgrDb.dispatcher) { db().stories.insert(expired) } }
        show()
        compose.awaitNode(hasTestTag(StoriesTags.row(MARA)))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { storedTimestamps().none { it == expired.timestamp } }

        compose.onNode(hasTestTag(StoriesTags.row(MARA)) and hasText("3 updates · 2 h ago")).assertExists()
    }

    private fun top(tag: String): Float = compose.onNode(hasTestTag(tag)).fetchSemanticsNode().boundsInRoot.top

    private fun storedTimestamps(): List<Long> = runBlocking {
        withContext(MsgrDb.dispatcher) { db().stories.all().map { it.timestamp } }
    }

    /** AC1's fixture: Mara 3 unviewed (newest 2 h), Tenants Union 4 h, Jonas 7 h, Dad viewed 9 h, Priya 2 viewed. */
    private fun seedFixture() {
        seedConversations(
            direct(MARA, "Mara Okafor"),
            direct(JONAS, "Jonas Reyes"),
            direct(DAD, "Dad"),
            direct(PRIYA, "Priya Lal"),
            ConversationRow(id = TENANTS, kind = ConversationKind.Group, title = "Tenants Union"),
        )
        val stories =
            listOf(
                story(MARA, 2),
                story(MARA, 3),
                story(MARA, 5),
                story(DAD, 4, group = TENANTS),
                story(JONAS, 7),
                story(DAD, 9),
                story(PRIYA, 20),
                story(PRIYA, 22),
            )
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val dao = db().stories
                stories.forEach { check(dao.insert(it)) { "seed refused" } }
                listOf(story(DAD, 9), story(PRIYA, 20), story(PRIYA, 22)).forEach {
                    dao.markViewed(it.authorAci, it.timestamp)
                }
            }
        }
    }

    private fun story(
        author: String,
        hoursAgo: Long,
        group: String? = null,
    ) = StoredStory(
        authorAci = author,
        timestamp = now - hoursAgo * HOUR_MS,
        groupId = group,
        text = StoryText("x", "#1C2226", StoryFont.Body),
        receivedAt = now - hoursAgo * HOUR_MS,
    )

    private fun direct(
        aci: String,
        title: String,
    ) = ConversationRow(id = "c-$aci", kind = ConversationKind.Direct, peerAci = aci, title = title)

    private fun db(): MsgrDb = MsgrDb.get(targetContext())

    private fun hasTestTagPrefix(prefix: String): SemanticsMatcher = SemanticsMatcher("test tag starts with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    private val hasClick: SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    private companion object {
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        const val JONAS = "00000000-0000-4000-8000-0000000000a2"
        const val DAD = "00000000-0000-4000-8000-0000000000a3"
        const val PRIYA = "00000000-0000-4000-8000-0000000000a4"
        const val TENANTS = "tenants-union"
    }
}
