package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.23-ANDROID AC4 (and AC2's toolbar clause), through the production review route over a stored capture: "Add
 * text" is ONE node described exactly so, a switch (Role.Switch) that starts Off, goes On with a tap and Off with the
 * next, with its width and height each MEASURED at least 44dp, on a photo AND on a clip. The glyph "Aa" is no node of
 * its own. On a photo a tap turns Crop and Draw Off; on a clip Crop and Draw do not exist (a presence check) while Add
 * text sits inside the toolbar's top row (a layout measurement). Every wait is on the effect's own node, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraTextToolbarTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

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

    private val addText get() = compose.onNode(described("Add text") and hasTestTag(CameraTags.EDIT_TEXT))

    @Test
    fun aPhotosAddTextIsAnOffSwitchOfAtLeast44dpThatTurnsOnAndOffAndTurnsTheOtherToolsOff() {
        reviewPhotoViaRoute()

        addText.assertIsOff().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        addText.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        compose.onNode(described("Draw")).performClick()
        compose.onNode(described("Draw")).assertIsOn()
        addText.performClick()
        addText.assertIsOn()
        compose.onNode(described("Draw")).assertIsOff()
        compose.onNode(described("Crop and rotate")).assertIsOff()
        addText.performClick()
        addText.assertIsOff()
    }

    @Test
    fun aClipsAddTextIsAnOffSwitchOfAtLeast44dpInsideTheToolbarAndIsTheOnlyTool() {
        reviewVideoViaRoute()

        addText.assertIsOff().assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        addText.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        compose.onAllNodesWithContentDescription("Crop and rotate").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Draw").assertCountEquals(0)
        val toolbar = compose.onNodeWithTag(CameraTags.EDIT_TOOLBAR).getBoundsInRoot()
        val chip = addText.getBoundsInRoot()
        assertTrue("Add text $chip lies inside the toolbar row $toolbar", chip.left >= toolbar.left && chip.right <= toolbar.right)
        addText.performClick()
        addText.assertIsOn()
        addText.performClick()
        addText.assertIsOff()
    }

    @Test
    fun theGlyphIsNotANodeOfItsOwn() {
        reviewPhotoViaRoute()

        compose.onAllNodesWithText("Aa").assertCountEquals(0)
    }

    private fun reviewPhotoViaRoute() {
        val store = CaptureStore(targetContext())
        val id = store.newId().also { id -> store.open(id).use { it.write(fixtureJpeg()) } }
        compose.setContent { MsgrTheme { CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {}) } }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    private fun reviewVideoViaRoute() {
        val store = CaptureStore(targetContext())
        val id = store.newId()
        CaptureStore.prepareVideoTemp(targetContext())
        store.videoTemp(id).writeBytes(fakeVideoClip)
        store.sealVideo(id, store.videoTemp(id))
        compose.setContent { MsgrTheme { CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {}) } }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_VIDEO))
    }
}
