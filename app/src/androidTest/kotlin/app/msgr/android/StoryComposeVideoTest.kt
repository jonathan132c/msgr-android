package app.msgr.android

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.nav.MsgrRoutes
import app.msgr.android.ui.stories.StoriesTags
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.android.ui.stories.StoryComposeVideoProbe
import app.msgr.android.ui.stories.StoryComposeVideoSample
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-23.8-ANDROID AC5b on the production route: a picked video's duration is read from its content Uri by
 * StoryClipDuration and judged by the 30 s rule. A 31 s clip (encoded on the device by StoryVideoFixture, no committed
 * binary) shows "Videos can be up to 30 seconds", is not kept and leaves Post disabled; a 30 s clip is kept, previews
 * MUTED (volume 0) and in a loop, and enables Post.
 */
@RunWith(AndroidJUnit4::class)
class StoryComposeVideoTest : StoryComposeDeviceTest() {
    private val samples = CopyOnWriteArrayList<StoryComposeVideoSample>()

    @After
    fun stopObserving() {
        StoryComposeVideoProbe.onSample = null
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /**
     * The preview sits inside the canvas's clickable PICK_MEDIA box, which merges its descendants: in the merged tree
     * the box keeps its own test tag and the preview's is merged away, so the preview is looked up unmerged.
     */
    private fun previewShown(): Boolean {
        val preview = compose.onAllNodes(hasTestTag(StoryComposeTags.VIDEO_PREVIEW), useUnmergedTree = true)
        return preview.fetchSemanticsNodes().isNotEmpty()
    }

    private fun openVideoTabPicking(durationMs: Int) {
        val clip = pickedFile("story-$durationMs.mp4", StoryVideoFixture.mp4(durationMs = durationMs))
        pick = { request ->
            assertEquals("video picks ask for video only", ActivityResultContracts.PickVisualMedia.VideoOnly, request.mediaType)
            clip
        }
        host()
        awaitStoriesReady()
        compose.onNodeWithTag(StoriesTags.NEW_TEXT).performClick()
        awaitRoute(MsgrRoutes.STORY_COMPOSE)
        val videoTab = hasText("Video") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(videoTab) }
        compose.onNode(videoTab).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { picker.requests.isNotEmpty() }
    }

    @Test
    fun aThirtyOneSecondVideoIsRefusedWithTheLimitMessageAndPostStaysDisabled() {
        openVideoTabPicking(THIRTY_ONE_SECONDS)

        compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(StoryComposeTags.VIDEO_TOO_LONG)) }
        compose.onNode(hasText("Videos can be up to 30 seconds")).assertExists()
        compose.onNodeWithTag(StoryComposeTags.POST).assertIsNotEnabled()
        assertTrue("a refused clip was kept", !previewShown())
    }

    @Test
    fun aThirtySecondVideoIsKeptPreviewsMutedInALoopAndEnablesPost() {
        StoryComposeVideoProbe.onSample = { samples += it }
        openVideoTabPicking(THIRTY_SECONDS)

        compose.waitUntil(ASYNC_TIMEOUT_MS) { previewShown() }
        compose.onNode(hasText("Videos can be up to 30 seconds")).assertDoesNotExist()
        compose.onNodeWithTag(StoryComposeTags.POST).assertIsEnabled()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { samples.any { it.event == "playing=true" || it.event == "frame" } }
        assertTrue("an unmuted preview: ${samples.map { it.volume }}", samples.all { it.volume == 0f })
        assertTrue("a preview that is not a loop", samples.all { it.repeatMode == Player.REPEAT_MODE_ONE })
    }

    private companion object {
        const val THIRTY_SECONDS = 30_000
        const val THIRTY_ONE_SECONDS = 31_000
    }
}
