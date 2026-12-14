package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.content.Content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.11-ANDROID AC1, through MainActivity over the fake camera and the TLS relay: the Stories tab's New photo
 * story button opens the camera in ONE tap (no Camera/Photos menu), its review shows the Send to sheet with My story
 * checked and "Send to 1", and Send posts exactly one story (one Content.Story to the accepted chat, no chat message,
 * one upload, one own stories row) and lands back on the Stories tab with the capture cache empty. Every wait is on the
 * effect's own signal (a node, the stories table, the relay's record), bounded by ASYNC_TIMEOUT_MS; the story post
 * itself, after the launch's pre-key refresh has settled, by STORY_POST_TIMEOUT_MS.
 */
@RunWith(AndroidJUnit4::class)
class CameraStoriesEntryTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val camera = FakeCameraRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    private val audience =
        object : ExternalResource() {
            override fun before() {
                seedStoryAudience(mara)
            }
        }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(camera)
            .around(audience)
            .around(compose)

    /**
     * Settles the launch's pre-key refresh (PUT /v1/keys, then the protocol lock it held) before the camera opens: on
     * the emulator that first pool generation was measured past the 10 s bound, and a camera opened under it missed
     * that bound too. Every later wait then measures the camera and the post, not the launch.
     */
    private fun openCamera() {
        relay.mailbox.awaitSharePreKeyRefresh()
        compose.openCameraFromStories()
    }

    private fun photoReview() {
        openCamera()
        compose.awaitNode(described("Take photo"))
        compose.onNode(described("Take photo")).performClick()
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    @Test
    fun newPhotoStoryOpensTheCameraInOneTapWithNoPhotosMenu() {
        openCamera()

        compose.onAllNodes(hasText("Photos") and hasClickAction()).assertCountEquals(0)
        compose.onAllNodes(hasText("Camera") and hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun theReviewShowsMyStoryCheckedAndSendToOne() {
        photoReview()

        compose.awaitNode(hasTestTag(CameraTags.sendRow("story")))
        compose.onNodeWithTag(CameraTags.SEND_SHEET).assertExists()
        compose.onNodeWithTag(CameraTags.sendRow("story")).assertIsOn()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertIsEnabled().assertTextEquals("Send to 1")
    }

    @Test
    fun sendPostsOneStoryAndReturnsToTheStoriesTab() {
        photoReview()
        compose.awaitNode(hasTestTag(CameraTags.sendRow("story")))
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).assertTextEquals("Send to 1")
        // A story-only send answers only once the story is POSTED (no chat row to close on first): strip, upload and
        // one encrypted send per audience peer under the protocol lock, which openCamera() already found settled.
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()

        // The post's own end: the review leaves for Stories, or the sheet shows its failure line (fail fast, named).
        val failed = hasTestTag(CameraTags.SEND_ERROR)
        compose.waitUntil(STORY_POST_TIMEOUT_MS) { exists(heading("Stories")) || exists(failed) }
        assertFalse("the story send failed: the sheet shows its error line", exists(failed))
        compose.awaitNode(heading("Stories"))
        compose.awaitNoNode(hasTestTag(CameraTags.REVIEW))
        compose.awaitNoNode(hasTestTag(CameraTags.SCREEN))
        compose.onAllNodes(heading("Chats")).assertCountEquals(0)
        compose.waitUntil(ASYNC_TIMEOUT_MS) { ownStories().size == 1 && relay.opened().isNotEmpty() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { captureFiles().isEmpty() }
        assertEquals("own stories", 1, ownStories().size)
        val opened = relay.opened()
        assertEquals("story documents to the peer: $opened", 1, opened.count { it is Content.Story })
        assertEquals("chat messages to the peer: $opened", 0, opened.count { it is Content.Attachment })
        val uploads = relay.bodies.count { it.first == "POST /v1/attachments/upload-url" }
        assertEquals("upload-url requests (the story's only)", 1, uploads)
    }

    private fun exists(matcher: SemanticsMatcher): Boolean = compose
        .onAllNodes(matcher)
        .fetchSemanticsNodes()
        .isNotEmpty()

    private companion object {
        /** The story post's bound: strip, upload and one encrypted send per audience peer over the TLS relay. */
        const val STORY_POST_TIMEOUT_MS = 45_000L
    }
}
