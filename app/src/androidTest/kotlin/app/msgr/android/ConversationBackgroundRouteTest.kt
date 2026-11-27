package app.msgr.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-29.1-ANDROID: a conversation's chat background, end to end on ConversationRoute over the app's real msgr.db.
 * The system photo picker cannot be driven from instrumentation, so the route's own PickVisualMedia launcher is
 * answered by [StubPhotoPicker] — an ActivityResultRegistry provided as LocalActivityResultRegistryOwner, the seam
 * rememberLauncherForActivityResult itself reads — which records the request and hands back a JPEG this test wrote.
 * Production code has no test seam: the launcher, the re-encode and the SQLCipher write are the shipped ones.
 *
 * "Killed and relaunched" (AC4) is the repo's restart idiom: the activity is closed, msgr.db closed (as a new process
 * finds it), a new activity composes the route again and reads the background back from the reopened file; the true
 * force-stop on a device is a pending step in docs/manual-tests.md. Every wait is on the node or stored row it needs,
 * bounded by [ASYNC_TIMEOUT_MS]; an absence is asserted only after [settleBackgroundReads].
 */
@RunWith(AndroidJUnit4::class)
class ConversationBackgroundRouteTest {
    private val compose = createEmptyComposeRule()

    // Same order as ConversationReactionDismissTest: the database is reset before the credentials are seeded.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val picker = StubPhotoPicker()
    private val changeLabel get() = targetContext().getString(R.string.conversation_change_background)
    private val removeLabel get() = targetContext().getString(R.string.conversation_remove_background)

    @Before
    fun seed() = runBlocking {
        val dao = conversationDao()
        dao.upsert(ConversationFixture.conversation(MARA))
        dao.upsert(ConversationFixture.conversation(JO).copy(peerAci = JO_ACI, title = JO_TITLE))
        withContext(MsgrDb.dispatcher) {
            val messages = MsgrDb.get(targetContext()).messages
            listOf(
                text("m1", MARA, ConversationFixture.MARA_ACI, "Did the draft come through?", minute = 1),
                text(CALL, MARA, SERVED_ACI, "Yes, reading it now.", minute = 2),
                text("j1", JO, JO_ACI, "Lunch tomorrow?", minute = 3),
            ).forEach { check(messages.insertMessage(it, incoming = false)) { "seeding ${it.id} was refused" } }
        }
    }

    /** AC1: a long press outside every bubble offers the background option; one on a bubble keeps its own menu. */
    @Test
    fun aBackgroundLongPressOffersTheOptionAndABubbleLongPressKeepsItsMenu() {
        launch(mutableStateOf(MARA)).use {
            val point = uncoveredPoint()
            compose.onNodeWithTag(ConversationTags.BACKGROUND_AREA).performTouchInput { longClick(point) }
            compose.awaitNode(hasTestTag(ConversationTags.BACKGROUND_OPTIONS))
            compose.onNode(hasText(changeLabel) and hasClickAction()).assertExists()
            // No background yet: nothing to remove, and no message menu for a press that was on no bubble.
            compose.onNode(hasText(removeLabel)).assertDoesNotExist()
            compose.onNodeWithTag(ConversationTags.MESSAGE_MENU).assertDoesNotExist()
            pressBack(it)
            compose.awaitNoNode(hasTestTag(ConversationTags.BACKGROUND_OPTIONS))

            // Beside a bubble, inside its full-width row: still the background, not the message's menu.
            val beside = besideBubble(CALL)
            compose.onNodeWithTag(ConversationTags.BACKGROUND_AREA).performTouchInput { longClick(beside) }
            compose.awaitNode(hasTestTag(ConversationTags.BACKGROUND_OPTIONS))
            compose.onNodeWithTag(ConversationTags.MESSAGE_MENU).assertDoesNotExist()
            pressBack(it)
            compose.awaitNoNode(hasTestTag(ConversationTags.BACKGROUND_OPTIONS))

            // The route ignores a bubble's long press until its runtime is up, so press (bounded) until the menu opens;
            // no press on the bubble may ever open the background sheet.
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.onNodeWithTag(ConversationTags.bubble(CALL)).performTouchInput { longClick() }
                compose.waitForIdle()
                val sheets = compose.onAllNodes(hasTestTag(ConversationTags.BACKGROUND_OPTIONS)).fetchSemanticsNodes()
                assertTrue("a bubble long press opened the background sheet", sheets.isEmpty())
                compose.onAllNodes(hasTestTag(ConversationTags.MESSAGE_MENU)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag(ConversationTags.BACKGROUND_OPTIONS).assertDoesNotExist()
        }
    }

    /** AC2: overflow → "Change chat background" → the picker (images only) → the photo fills the list's area. */
    @Test
    fun theOverflowEntryOpensThePickerAndThePickedPhotoBecomesTheBackground() {
        picker.answer = writePhoto()
        launch(mutableStateOf(MARA)).use {
            chooseFromOverflow(changeLabel)

            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
            val request = picker.requests.single() as PickVisualMediaRequest
            assertEquals("picker media type", ActivityResultContracts.PickVisualMedia.ImageOnly, request.mediaType)
            // Drawn exactly over the message list's area: behind the rows, below the header, above the composer.
            val photo = bounds(ConversationTags.CHAT_BACKGROUND)
            assertEquals("background bounds vs the list's area", bounds(ConversationTags.BACKGROUND_AREA), photo)
            val overflow = bounds(ConversationTags.OVERFLOW_BUTTON)
            assertTrue("header overlaps the photo: $overflow vs $photo", overflow.bottom <= photo.top + EDGE_PX)
            val composer = bounds(ConversationTags.COMPOSER_FIELD)
            assertTrue("composer overlaps the photo: $composer vs $photo", composer.top >= photo.bottom - EDGE_PX)
            // The stored background is the chosen photo, re-encoded: its colour, at most the 1600 px edge.
            assertIsThePhoto(checkNotNull(stored(MARA)) { "no conversation_backgrounds row for $MARA" })
        }
    }

    /** AC2's other boundary: a cancelled picker stores and shows nothing. */
    @Test
    fun aCancelledPickerChangesNothing() {
        picker.answer = null
        launch(mutableStateOf(MARA)).use {
            chooseFromOverflow(changeLabel)

            assertEquals("picker launches", 1, picker.requests.size)
            settleBackgroundReads()
            compose.onNodeWithTag(ConversationTags.CHAT_BACKGROUND).assertDoesNotExist()
            assertNull("a cancelled pick stored a background", stored(MARA))
        }
    }

    /** AC3: a background set in one conversation is that conversation's only. */
    @Test
    fun aBackgroundAppliesToItsConversationOnly() {
        picker.answer = writePhoto()
        val open = mutableStateOf(MARA)
        launch(open).use {
            chooseFromOverflow(changeLabel)
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))

            compose.runOnUiThread { open.value = JO }
            compose.awaitNode(hasText(JO_TITLE))
            settleBackgroundReads()
            compose.onNodeWithTag(ConversationTags.CHAT_BACKGROUND).assertDoesNotExist()
            assertNull("the other conversation got a row", stored(JO))

            compose.runOnUiThread { open.value = MARA }
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
        }
    }

    /** AC4: after the activity is gone and msgr.db reopened, the conversation still renders its background. */
    @Test
    fun aBackgroundIsReloadedAfterARelaunch() {
        picker.answer = writePhoto()
        launch(mutableStateOf(MARA)).use {
            chooseFromOverflow(changeLabel)
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
        }
        val before = checkNotNull(stored(MARA)) { "nothing stored before the relaunch" }

        closeMsgrDb()
        launch(mutableStateOf(MARA)).use {
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
            val area = bounds(ConversationTags.BACKGROUND_AREA)
            assertEquals("background bounds", area, bounds(ConversationTags.CHAT_BACKGROUND))
            assertTrue("reloaded bytes differ", before.contentEquals(stored(MARA)))
        }
    }

    /** AC5: Remove in the long-press sheet restores the default background, and it stays removed after a relaunch. */
    @Test
    fun removeInTheSheetRestoresTheDefaultBackground() {
        picker.answer = writePhoto()
        launch(mutableStateOf(MARA)).use {
            chooseFromOverflow(changeLabel)
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))

            val point = uncoveredPoint()
            compose.onNodeWithTag(ConversationTags.BACKGROUND_AREA).performTouchInput { longClick(point) }
            compose.awaitNode(hasTestTag(ConversationTags.BACKGROUND_OPTIONS))
            compose.onNode(hasText(removeLabel) and hasClickAction()).performClick()

            compose.awaitNoNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
            compose.onNodeWithTag(ConversationTags.BACKGROUND_OPTIONS).assertDoesNotExist()
            assertNull("the row survived Remove", stored(MARA))
        }
        closeMsgrDb()
        launch(mutableStateOf(MARA)).use {
            settleBackgroundReads()
            compose.onNodeWithTag(ConversationTags.CHAT_BACKGROUND).assertDoesNotExist()
        }
    }

    /** AC5 from the overflow menu: its Remove entry shows only while a background is set, and restores the default. */
    @Test
    fun removeInTheOverflowMenuRestoresTheDefaultBackground() {
        picker.answer = writePhoto()
        launch(mutableStateOf(MARA)).use {
            compose.onNodeWithTag(ConversationTags.OVERFLOW_BUTTON).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.OVERFLOW_MENU))
            compose.onNode(hasText(removeLabel)).assertDoesNotExist()
            compose.onNode(hasText(changeLabel) and hasClickAction()).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))

            chooseFromOverflow(removeLabel)

            compose.awaitNoNode(hasTestTag(ConversationTags.CHAT_BACKGROUND))
            assertNull("the row survived Remove", stored(MARA))
        }
    }

    /** Opens the header's overflow menu and taps the entry labelled [label]. */
    private fun chooseFromOverflow(label: String) {
        compose.onNodeWithTag(ConversationTags.OVERFLOW_BUTTON).performClick()
        compose.awaitNode(hasText(label) and hasClickAction())
        compose.onNode(hasText(label) and hasClickAction()).performClick()
    }

    /**
     * A point in the list's area, in its own coordinates, that no row covers: the middle of the larger measured band
     * above or below the two seeded rows (two short messages leave most of the list empty on any phone).
     */
    private fun uncoveredPoint(): Offset {
        val area = bounds(ConversationTags.BACKGROUND_AREA)
        val rows = bounds(ConversationTags.message("m1")).union(bounds(ConversationTags.message(CALL)))
        val above = rows.top - area.top
        val below = area.bottom - rows.bottom
        check(maxOf(above, below) > MIN_GAP_PX) { "no uncovered band beside the messages: $area vs $rows" }
        val y = if (above >= below) above / 2 else rows.bottom - area.top + below / 2
        return Offset(area.width / 2, y)
    }

    /**
     * A point in the list's area, in its own coordinates, inside message [id]'s full-width row but beside its bubble:
     * the middle of the measured empty span between the row's edge and the bubble, at the bubble's vertical centre.
     */
    private fun besideBubble(id: String): Offset {
        val area = bounds(ConversationTags.BACKGROUND_AREA)
        val row = bounds(ConversationTags.message(id))
        val bubble = bounds(ConversationTags.bubble(id))
        val start = bubble.left - row.left
        val end = row.right - bubble.right
        check(maxOf(start, end) > MIN_GAP_PX) { "no empty space beside bubble $id: row $row vs bubble $bubble" }
        val x = if (start >= end) row.left + start / 2 else bubble.right + end / 2
        return Offset(x - area.left, bubble.center.y - area.top)
    }

    private fun Rect.union(other: Rect): Rect = Rect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /**
     * Launches a fresh activity composing the route for [open]'s conversation (a new destination per id, as the nav
     * graph composes it) under [picker], and waits for its composer.
     */
    private fun launch(open: MutableState<String>): ActivityScenario<ComponentActivity> {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.onActivity { activity ->
            activity.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                    MsgrTheme {
                        key(open.value) {
                            ConversationRoute(
                                conversationId = open.value,
                                lifecycle = ProcessLifecycleOwner.get().lifecycle,
                                onBack = {},
                            )
                        }
                    }
                }
            }
        }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        compose.awaitNode(hasTestTag(ConversationTags.message("m1")))
        return scenario
    }

    private fun pressBack(scenario: ActivityScenario<ComponentActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /**
     * The completion signal for "no background": every background read is a query on msgr.db's single-writer
     * dispatcher started from a composition effect, so after the frame settles a barrier on that dispatcher has run
     * behind it (twice: once for the store's open, once for its first read), and the next idle frame shows the result.
     */
    private fun settleBackgroundReads() = repeat(2) {
        compose.waitForIdle()
        runBlocking { withContext(MsgrDb.dispatcher) {} }
        compose.waitForIdle()
    }

    /** Conversation [id]'s stored background bytes, read on the single writer. */
    private fun stored(id: String): ByteArray? = runBlocking {
        withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).backgrounds.background(id) }
    }

    /** [jpeg] decodes to the photo [writePhoto] wrote: its colour at the centre, its edge within 1600 px. */
    private fun assertIsThePhoto(jpeg: ByteArray) {
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)) { "stored bytes are no image" }
        assertTrue("stored edge ${bitmap.width}x${bitmap.height}", maxOf(bitmap.width, bitmap.height) <= MAX_EDGE)
        val centre = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        val channels = listOf(Color.red(centre) to RED, Color.green(centre) to GREEN, Color.blue(centre) to BLUE)
        assertTrue("stored colour #${Integer.toHexString(centre)}", channels.all { (a, b) -> abs(a - b) <= JPEG_SLACK })
        bitmap.recycle()
    }

    /** A solid-colour JPEG in the app's cache, as a file Uri the route's content resolver opens like a picked photo. */
    private fun writePhoto(): Uri {
        val bitmap = Bitmap.createBitmap(PHOTO_WIDTH, PHOTO_HEIGHT, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(RED, GREEN, BLUE))
        val file = File(targetContext().cacheDir, "chat-background.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, PHOTO_QUALITY, it) }
        bitmap.recycle()
        return Uri.fromFile(file)
    }

    private fun text(
        id: String,
        conversationId: String,
        sender: String,
        body: String,
        minute: Int,
    ): MessageRow = MessageRow(
        id = id,
        conversationId = conversationId,
        senderAci = sender,
        sentAt = ConversationFixture.at(9, minute),
        body = body,
        status = MessageStatus.Read,
    )

    /**
     * The photo picker's stand-in: an ActivityResultRegistry that records each launch's input and answers it at once
     * with [answer] (null = the user cancelled), through the same registry callback the real picker's result takes.
     */
    private class StubPhotoPicker : ActivityResultRegistryOwner {
        @Volatile
        var answer: Uri? = null
        val requests = CopyOnWriteArrayList<Any?>()

        override val activityResultRegistry: ActivityResultRegistry =
            object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    requests += input
                    dispatchResult(requestCode, answer)
                }
            }
    }

    private companion object {
        const val MARA = "mara"
        const val JO = "jo"
        const val JO_ACI = "00000000-0000-4000-8000-0000000000c1"
        const val JO_TITLE = "Jo Lindqvist"

        /** This device's reply in Mara's chat: the bubble AC1 long-presses. */
        const val CALL = "m2"
        const val PHOTO_WIDTH = 2400
        const val PHOTO_HEIGHT = 1800
        const val PHOTO_QUALITY = 95
        const val RED = 30
        const val GREEN = 120
        const val BLUE = 200
        const val JPEG_SLACK = 12
        const val MAX_EDGE = 1600
        const val EDGE_PX = 1f
        const val MIN_GAP_PX = 48f
    }
}
