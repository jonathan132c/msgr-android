package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.camera.CaptureSender
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.CameraDestination
import app.msgr.core.camera.CaptureSendPlan
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * MSGR-31.11-ANDROID AC2 over the production [CameraReviewRoute] for the Stories entry, with a recording sender and a
 * real msgr.db (Mara's chat, Stories on by default): the review STARTS with My story On and "Send to 1" (red on the
 * base, where nothing is preselected). View once then leaves My story unchecked, inert ("Not available for view-once"),
 * MEASURED at 45 % (the tile blended with the sheet, CameraViewOnceScreenTest's pixel method), and Send disabled
 * ("Choose who to send to") until another recipient is picked; the pick made through Mara sends a view-once plan for
 * her alone. The checked/enabled semantics and the measured dimming are separate assertions.
 */
@RunWith(AndroidJUnit4::class)
class CameraStoriesViewOnceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val sends = CopyOnWriteArrayList<CaptureSendPlan>()
    private var density = Density(1f)
    private var tile = Color.Unspecified

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(compose)

    @After
    fun clean() {
        captureDir().deleteRecursively()
    }

    private fun review() {
        val id = runBlocking {
            MsgrDb.get(targetContext()).conversations.upsert(ConversationFixture.conversation())
            val store = CaptureStore(targetContext())
            store.newId().also { captureId -> store.open(captureId).use { it.write(fixtureJpeg()) } }
        }
        val sender = CaptureSender { _, plan, _, _, _ -> sends += plan }
        compose.setContent {
            density = LocalDensity.current
            MsgrTheme {
                tile = MsgrColors.bannerTileDirect
                CameraReviewRoute(
                    captureId = id,
                    onRetake = {},
                    onDiscarded = {},
                    onSent = {},
                    destination = CameraDestination.Stories,
                    sender = sender,
                )
            }
        }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
        compose.awaitNode(hasTestTag(CameraTags.sendRow("story")))
        compose.awaitNode(hasTestTag(CameraTags.sendRow("chat:mara")))
    }

    private fun row(key: String): SemanticsNodeInteraction {
        val tag = hasTestTag(CameraTags.sendRow(key))
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(tag)
        return compose.onNode(tag)
    }

    private fun send() = compose.onNodeWithTag(CameraTags.SEND_BUTTON)

    private fun viewOnce() = compose.onNodeWithTag(CameraTags.VIEW_ONCE)

    @Test
    fun theReviewStartsWithMyStoryOnAndSendToOne() {
        review()

        row("story").assertIsOn()
        row("chat:mara").assertIsOff()
        send().assertIsEnabled().assertTextEquals("Send to 1")
    }

    @Test
    fun viewOnceUnchecksAndDisablesMyStoryAndSendUntilAnotherRecipientIsPicked() {
        review()
        send().assertTextEquals("Send to 1")

        viewOnce().performClick()

        row("story").assertIsOff().assertIsNotEnabled().assertTextContains("Not available for view-once")
        send().assertIsNotEnabled().assertTextEquals("Choose who to send to")
        send().performClick()
        row("story").performClick()
        compose.waitForIdle()
        assertEquals("sends recorded while My story was the only pick", 0, sends.size)
        send().assertIsNotEnabled().assertTextEquals("Choose who to send to")

        // The tap on the inert row kept the pick: View once off again gives My story back, checked.
        viewOnce().performClick()
        row("story").assertIsOn()
        send().assertTextEquals("Send to 1")
    }

    @Test
    fun pickingMaraWithViewOnceOnSendsHerAViewOnceMessageAndNoStory() {
        review()
        viewOnce().performClick()

        row("chat:mara").performClick()

        send().assertIsEnabled().assertTextEquals("Send to 1")
        send().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { sends.isNotEmpty() }
        val plan = sends.single()
        assertFalse("the plan's story: $plan", plan.story)
        assertTrue("the plan's viewOnce: $plan", plan.viewOnce)
        assertEquals("the plan's chats", listOf("mara"), plan.chats.map { it.id })
    }

    @Test
    fun viewOnceOffAgainRestoresMyStoryBesideMara() {
        review()
        row("chat:mara").performClick()
        send().assertTextEquals("Send to 2")
        viewOnce().performClick()
        send().assertTextEquals("Send to 1")

        viewOnce().performClick()

        row("story").assertIsOn()
        send().assertTextEquals("Send to 2")
    }

    @Test
    fun myStoryIsMeasuredAtFortyFivePercentWhileViewOnceIsOn() {
        review()
        val off = storyTileAndBackdrop()
        assertColor("the tile at full opacity", tile.compositeOver(off.second), off.first, tolerance = 2)

        viewOnce().performClick()
        compose.waitForIdle()

        val on = storyTileAndBackdrop()
        val full = tile.compositeOver(on.second)
        val alpha = CameraSendDimens.DISABLED_ALPHA
        val expected =
            Color(
                red = on.second.red + alpha * (full.red - on.second.red),
                green = on.second.green + alpha * (full.green - on.second.green),
                blue = on.second.blue + alpha * (full.blue - on.second.blue),
            )
        assertColor("the tile at 45 % over the sheet", expected, on.first, tolerance = 3)
        assertTrue("the tile did not change: ${off.first.channels()}", off.first != on.first)
    }

    /** The My story avatar tile's pixel (clear of its initials) and the sheet's pixel beside the row. */
    private fun storyTileAndBackdrop(): Pair<Color, Color> {
        val image = row("story").captureToImage().toPixelMap()
        val centre = image.height / 2
        val tilePixel = image[px(TILE_X_DP), centre - px(TILE_ABOVE_CENTRE_DP)]
        val backdrop = image[px(BACKDROP_X_DP), centre]
        return tilePixel to backdrop
    }

    private fun px(value: Float): Int = (value * density.density).toInt()

    private fun Color.channels(): List<Int> {
        val argb = toArgb()
        return listOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }

    private fun assertColor(
        what: String,
        expected: Color,
        actual: Color,
        tolerance: Int,
    ) {
        val gaps = expected.channels().zip(actual.channels()) { e, a -> abs(e - a) }
        val message = "$what: expected ${expected.channels()} (+/-$tolerance), was ${actual.channels()}"
        assertTrue(message, gaps.all { it <= tolerance })
    }

    private companion object {
        // Row-local probes (dp), as CameraViewOnceScreenTest: the avatar tile starts at 4dp and is 38dp, the row 52dp.
        const val TILE_X_DP = 23f
        const val TILE_ABOVE_CENTRE_DP = 16f
        const val BACKDROP_X_DP = 1f
    }
}
