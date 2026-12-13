package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.CropRatio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-11.259-ANDROID nit 3, through the production review route. (a) The photo has ONE accessible node, and it says
 * what it shows: "Your photo" until an edit exists, "Photo with edits" after one; the edit overlay over it adds none
 * (its test tag stays). (b) A Free crop's frame is a "Crop frame" node with eight custom actions that move one edge
 * in or out by 5 %: invoking "Move left edge right" changes the stored rectangle AND the frame's measured bounds (its
 * left edge moves right by 5 % of the shown image, its right edge stays), an action that cannot move answers false, and
 * a preset's frame offers none. Every wait is on the probe's own signal, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditAccessibilityTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(probe)
            .around(compose)

    @After
    fun clean() {
        captureDir().deleteRecursively()
    }

    private val crop get() = compose.onNode(described("Crop and rotate") and hasTestTag(CameraTags.EDIT_CROP))
    private val draw get() = compose.onNode(described("Draw") and hasTestTag(CameraTags.EDIT_DRAW))
    private val frame get() = compose.onNodeWithTag(CameraTags.EDIT_CROP_FRAME)

    private fun photoNodes(description: String) = compose.onAllNodes(hasContentDescription(description), useUnmergedTree = true)

    @Test
    fun withACropToolOnAndNoEditThePhotoIsOneNodeNamedYourPhoto() {
        compose.reviewPhotoViaRoute()
        crop.performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CANVAS))

        photoNodes("Photo with edits").assertCountEquals(0)
        photoNodes("Your photo").assertCountEquals(1)
    }

    @Test
    fun withDrawOnAndNoStrokeThePhotoIsOneNodeNamedYourPhoto() {
        compose.reviewPhotoViaRoute()
        draw.performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CANVAS))

        photoNodes("Photo with edits").assertCountEquals(0)
        photoNodes("Your photo").assertCountEquals(1)
    }

    @Test
    fun afterAStrokeThePhotoIsOneNodeNamedPhotoWithEditsAndTakingItBackNamesItYourPhotoAgain() {
        compose.reviewPhotoViaRoute()
        draw.performClick()
        compose.dragAStroke()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 1 }
        compose.waitForIdle()

        photoNodes("Photo with edits").assertCountEquals(1)
        photoNodes("Your photo").assertCountEquals(0)
        compose.onAllNodes(hasTestTag(CameraTags.EDIT_CANVAS), useUnmergedTree = true).assertCountEquals(1)

        compose.onNode(described("Undo stroke") and hasTestTag(CameraTags.EDIT_UNDO)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.isEmpty() }
        draw.performClick()
        compose.waitForIdle()

        compose.onAllNodes(hasTestTag(CameraTags.EDIT_CANVAS), useUnmergedTree = true).assertCountEquals(0)
        photoNodes("Photo with edits").assertCountEquals(0)
        photoNodes("Your photo").assertCountEquals(1)
    }

    @Test
    fun aFreeCropFrameOffersEightEdgeActionsAndTheyMoveTheFrame() {
        // A photo wide enough that the crop's whole-pixel rectangle (a 64 px fixture rounds 5 % to 3 px) is within 2 px.
        compose.reviewPhotoViaRoute(fixtureJpeg(width = WIDE_W, height = WIDE_H))
        crop.performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CROP_FRAME))
        compose.onNodeWithTag(CameraTags.cropRatio(CropRatio.Free.name)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.crop?.ratio == CropRatio.Free }
        compose.waitForIdle()
        val seed = probe.latest.crop!!.rect!!
        val before = frame.getBoundsInRoot()

        val config = frame.fetchSemanticsNode().config
        val labels = config[SemanticsActions.CustomActions].map { it.label }
        assertEquals("the eight edge actions", EDGE_LABELS, labels.toSet())
        assertEquals("each exactly once: $labels", EDGE_LABELS.size, labels.size)
        assertEquals("the frame's name", listOf("Crop frame"), config[SemanticsProperties.ContentDescription])
        assertTrue("the frame speaks its edges in percent: ${config[SemanticsProperties.StateDescription]}", config[SemanticsProperties.StateDescription].contains("Left 0%"))

        assertTrue("an edge that can move answers true", invoke("Move left edge right"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.crop?.rect?.left != seed.left }
        compose.waitForIdle()

        val moved = probe.latest.crop!!
        assertEquals("the crop stays Free", CropRatio.Free, moved.ratio)
        assertEquals("the left edge moved by one step", seed.left + STEP, moved.rect!!.left, EPSILON)
        assertEquals("the right edge stayed", seed.right, moved.rect!!.right, EPSILON)
        val after = frame.getBoundsInRoot()
        val density = compose.density
        val shift = with(density) { (after.left - before.left).toPx() }
        val expected = with(density) { before.width.toPx() } * STEP
        assertTrue("the frame's left edge moved right by 5 % of the image: $shift px, wanted $expected", abs(shift - expected) <= PX_TOLERANCE)
        assertEquals("the frame's right edge did not move", before.right.value, after.right.value, DP_TOLERANCE)
        assertTrue(
            "the frame narrowed by the same amount: ${before.width} -> ${after.width}",
            abs(with(density) { (before.width - after.width).toPx() } - expected) <= PX_TOLERANCE,
        )
        assertTrue(
            "the spoken state follows: ${frame.fetchSemanticsNode().config[SemanticsProperties.StateDescription]}",
            frame.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains("Left 5%"),
        )

        assertFalse("the right edge is at the image's border: it cannot move out", invoke("Move right edge right"))
        assertEquals("and nothing changed", seed.right, probe.latest.crop!!.rect!!.right, EPSILON)
    }

    @Test
    fun aPresetFramesHasNoEdgeActions() {
        compose.reviewPhotoViaRoute()
        crop.performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CROP_FRAME))
        compose.onNodeWithTag(CameraTags.cropRatio(CropRatio.Square.name)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.crop?.ratio == CropRatio.Square }
        compose.waitForIdle()

        val config = frame.fetchSemanticsNode().config
        val actions = if (SemanticsActions.CustomActions in config) config[SemanticsActions.CustomActions] else emptyList()
        assertTrue("a preset's frame is fixed: no actions, was ${actions.map { it.label }}", actions.isEmpty())
    }

    /** Runs the frame's custom action named [label] as an accessibility service would; what it answered. */
    private fun invoke(label: String): Boolean {
        val action = frame.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        var answer = false
        compose.runOnIdle { answer = action.action() }
        return answer
    }

    private companion object {
        const val STEP = 0.05f
        const val EPSILON = 1e-4f
        const val PX_TOLERANCE = 2f
        const val DP_TOLERANCE = 0.5f
        const val WIDE_W = 1000
        const val WIDE_H = 750
        val EDGE_LABELS =
            setOf(
                "Move top edge down",
                "Move top edge up",
                "Move bottom edge up",
                "Move bottom edge down",
                "Move left edge right",
                "Move left edge left",
                "Move right edge left",
                "Move right edge right",
            )
    }
}
