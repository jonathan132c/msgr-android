package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ViewerOffset
import app.msgr.core.messaging.AttachmentState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-5.8-ANDROID AC1/AC2: a normal photo opens from its conversation thumbnail — the real route, msgr.db and
 * encrypted attachment store under MainActivity — into the in-app viewer; zoom, pan and reset are asserted as measured
 * changes (the ViewerScale/ViewerOffset semantics and the photo's laid-out bounds), the accessible Close returns to the
 * same message position, and loading, a failed download with retry through the app's own attachment runtime, and
 * unreadable media each render a usable state. Nothing is uploaded and no other app is launched. Lifecycle rules —
 * expiry, deletion, app lock, view-once — are in ImageViewerLifecycleTest.
 */
@RunWith(AndroidJUnit4::class)
class ImageViewerTest {
    private val compose = createEmptyComposeRule()
    private val relay = AttachmentRelayRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(compose)

    /** The photo's thumbnail in the conversation (the viewer's photo carries the same description, but no click). */
    private val thumbnail = hasContentDescription("Photo") and hasClickAction()

    private fun openConversation() {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.LIST))
    }

    private fun assertSecureAndResumed(
        scenario: ActivityScenario<MainActivity>,
        label: String,
    ) {
        var secure = false
        scenario.onActivity { secure = it.isWindowSecure() }
        assertEquals("$label: FLAG_SECURE", true, secure)
        // The viewer is part of this activity: no other app (gallery, viewer) took the foreground.
        assertEquals("$label: activity state", Lifecycle.State.RESUMED, scenario.state)
    }

    @Test
    fun aConversationVideoPlaysInTheBubbleAndCanEnterFullScreen() {
        val clip = StoryVideoFixture.mp4()
        val pointer = storedPhotoPointer("video", clip.size.toLong()).copy(contentType = "video/mp4")
        seedPhotoConversation(receivedPhoto("video", pointer, AttachmentState.Ready))
        storePlaintext("video", clip)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            val play = hasText("Play video") and hasClickAction()
            compose.awaitNode(play)
            compose.onNode(play).performClick()
            compose.awaitNode(hasTestTag("conversation.video.inline"))
            val fullScreen = hasText("Full screen") and hasClickAction()
            compose.onNode(fullScreen).performClick()
            compose.awaitNode(hasTestTag("conversation.video.full_screen"))
            assertSecureAndResumed(scenario, "video full screen")
        }
    }

    @Test
    fun aThumbnailOpensTheViewerWhoseZoomPanAndResetAreMeasuredAndCloseReturnsToTheSameMessage() {
        val photo = testAsset(GPS_TAGGED_ASSET)
        seedMixedHeightConversation()
        // Mid-history, so the return position is checked away from the newest message.
        val pointer = storedPhotoPointer(PHOTO, photo.size.toLong())
        seedPhotoConversation(receivedPhoto(PHOTO, pointer, AttachmentState.Ready).copy(sentAt = HISTORY_AT))
        storePlaintext(PHOTO, photo)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            compose.scrollListToNode(ConversationTags.LIST, hasTestTag(ConversationTags.message(PHOTO)))
            compose.awaitNode(thumbnail)
            val reference = compose.captureReference()

            compose.onNode(thumbnail).performClick()

            compose.awaitNode(viewerImage)
            assertSecureAndResumed(scenario, "viewer open")
            assertEquals("scale as opened", 1f, compose.viewerScale())
            val fitted = compose.onNode(viewerImage).getUnclippedBoundsInRoot()

            // Double tap: zoom in, measured on the laid-out photo too. Its layout size stays the viewport's; the scale
            // about the centre shows as its origin moving out: by (scale - 1) / 2 of its width, past the screen's edge.
            compose.onNode(viewerImage).performTouchInput { doubleClick(center) }
            compose.awaitViewerScale { it > 2f }
            val zoomed = compose.onNode(viewerImage).getUnclippedBoundsInRoot()
            val fittedWidth = fitted.right - fitted.left
            assertTrue("zoomed left ${zoomed.left} vs fitted ${fitted.left}", zoomed.left < fitted.left - fittedWidth / 2)
            assertTrue("zoomed top ${zoomed.top} vs fitted ${fitted.top}", zoomed.top < fitted.top)

            // Pan while zoomed: the photo moves with the finger.
            val before = compose.viewerImageNode().config[ViewerOffset]
            compose.onNode(viewerImage).performTouchInput { swipe(center, center + Offset(-width / 4f, -height / 8f)) }
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                compose.waitForIdle()
                compose.viewerImageNode().config[ViewerOffset].x < before.x
            }
            val panned = compose.onNode(viewerImage).getUnclippedBoundsInRoot()
            assertTrue("panned left edge ${panned.left} vs zoomed ${zoomed.left}", panned.left < zoomed.left)

            // Double tap again: back to fitted, same bounds.
            compose.onNode(viewerImage).performTouchInput { doubleClick(center) }
            compose.awaitViewerScale { it == 1f }
            assertEquals("reset bounds", fitted, compose.onNode(viewerImage).getUnclippedBoundsInRoot())

            // Pinch: zoom in by spreading two fingers; then the accessibility "Reset zoom" action.
            compose.onNode(viewerImage).performTouchInput {
                val near = Offset(PINCH_START_PX, 0f)
                val far = Offset(width / 3f, 0f)
                pinch(center - near, center - far, center + near, center + far)
            }
            compose.awaitViewerScale { it > 1.5f }
            val reset = compose.viewerImageNode().config[SemanticsActions.CustomActions].single { it.label == "Reset zoom" }
            compose.runOnUiThread { reset.action() }
            compose.awaitViewerScale { it == 1f }

            // The accessible Close: a 44dp button with its own description.
            val close = compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_CLOSE))
            close.assertHeightIsAtLeast(44.dp).assertWidthIsAtLeast(44.dp)
            close.assertContentDescriptionEquals("Close image")
            close.performClick()

            compose.awaitGone(hasTestTag(ConversationTags.IMAGE_VIEWER))
            compose.waitForIdle()
            compose.assertReferenceHeld(reference, MIXED_NEWEST, "after closing the viewer")
            // An ordinary photo is not consumed by viewing: still Ready, still stored, and it opens again.
            assertEquals("stored state", AttachmentState.Ready, storedMessage(PHOTO)?.attachments?.single()?.state)
            assertEquals("stored files", listOf("$PHOTO/0"), attachmentFiles())
            compose.onNode(thumbnail).performClick()
            compose.awaitNode(viewerImage)
            assertEquals("uploads while viewing", emptyList<String>(), relay.uploads(photo))
        }
    }

    @Test
    fun backClosesTheViewerAndALongPressOpensTheMenuNotTheViewer() {
        val photo = testAsset(GPS_TAGGED_ASSET)
        seedPhotoConversation(receivedPhoto(PHOTO, storedPhotoPointer(PHOTO, photo.size.toLong()), AttachmentState.Ready))
        storePlaintext(PHOTO, photo)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            compose.awaitNode(thumbnail)

            // MSGR-5.10's long-press still wins on a tappable bubble, and its release opens nothing.
            compose.onNode(thumbnail).performTouchInput { longClick() }
            compose.awaitNode(hasTestTag(ConversationTags.MESSAGE_MENU))
            compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER)).assertDoesNotExist()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitGone(hasTestTag(ConversationTags.MESSAGE_MENU))

            compose.onNode(thumbnail).performClick()
            compose.awaitNode(viewerImage)
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            compose.awaitGone(hasTestTag(ConversationTags.IMAGE_VIEWER))
            // Back closed the viewer only: the conversation is still on screen.
            compose.awaitNode(thumbnail)
            assertSecureAndResumed(scenario, "after Back")
        }
    }

    @Test
    fun aFailedDownloadRetriesThroughTheAttachmentRuntimeShowingLoadingThenThePhoto() {
        val plaintext = testAsset(GPS_TAGGED_ASSET)
        val sealed = SealedAttachment.of(plaintext, ATTACHMENT_ID)
        seedPhotoConversation(receivedPhoto(PHOTO, sealed.pointer, AttachmentState.Failed))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            val failedNote = hasText("Couldn't open attachment") and hasClickAction()
            compose.awaitNode(failedNote)
            compose.onNode(failedNote).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.IMAGE_VIEWER_FAILED))
            assertSecureAndResumed(scenario, "download failed")

            // The relay does not hold it yet: the retry is a real request (loading while it is held), and fails again.
            relay.holdDownloads()
            compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_RETRY)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.IMAGE_VIEWER_LOADING))
            relay.releaseDownloads()
            compose.waitUntil(ASYNC_TIMEOUT_MS) {
                relay.downloadUrlRequests(ATTACHMENT_ID) == 1 &&
                    compose.onAllNodes(hasTestTag(ConversationTags.IMAGE_VIEWER_RETRY)).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals("state after a refused retry", AttachmentState.Failed, storedMessage(PHOTO)?.attachments?.single()?.state)

            // Now it is there; held, so the loading state is on screen until the relay answers.
            relay.objects[ATTACHMENT_ID] = sealed.ciphertext
            relay.holdDownloads()
            compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_RETRY)).performClick()
            compose.awaitNode(hasTestTag(ConversationTags.IMAGE_VIEWER_LOADING))
            compose.awaitNode(
                hasAnyAncestor(hasTestTag(ConversationTags.IMAGE_VIEWER_LOADING)) and
                    SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
            )
            assertSecureAndResumed(scenario, "loading")
            relay.releaseDownloads()

            compose.awaitNode(viewerImage)
            assertEquals("state after the retry", AttachmentState.Ready, storedMessage(PHOTO)?.attachments?.single()?.state)
            assertEquals("stored files", listOf("$PHOTO/0"), attachmentFiles())
            assertEquals("uploads", emptyList<String>(), relay.uploads(plaintext))
            assertSecureAndResumed(scenario, "downloaded")
        }
    }

    @Test
    fun undecodableAndUndecryptablePhotosShowUnavailableWithoutRetryOrCrash() {
        val garbage = "not an image".toByteArray()
        seedPhotoConversation(
            receivedPhoto(UNDECODABLE, storedPhotoPointer(UNDECODABLE, garbage.size.toLong()), AttachmentState.Ready, minute = 10),
            receivedPhoto(UNDECRYPTABLE, storedPhotoPointer(UNDECRYPTABLE, garbage.size.toLong()), AttachmentState.Ready, minute = 11),
        )
        // Plaintext that is no image, and a file the EncryptedFile layer cannot open (raw bytes, no keyset header).
        storePlaintext(UNDECODABLE, garbage)
        EncryptedAttachmentStore(targetContext()).file(UNDECRYPTABLE, 0).apply { parentFile?.mkdirs() }.writeBytes(garbage)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openConversation()
            listOf(UNDECODABLE, UNDECRYPTABLE).forEach { id ->
                val note = hasText("Image unavailable") and hasClickAction() and hasAnyAncestor(hasTestTag(ConversationTags.message(id)))
                compose.awaitNode(note)
                compose.onNode(note).performClick()

                compose.awaitNode(hasTestTag(ConversationTags.IMAGE_VIEWER_UNAVAILABLE))
                compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_RETRY)).assertDoesNotExist()
                compose.onNode(viewerImage).assertDoesNotExist()
                assertSecureAndResumed(scenario, "$id unavailable")
                compose.onNode(hasTestTag(ConversationTags.IMAGE_VIEWER_CLOSE)).performClick()
                compose.awaitGone(hasTestTag(ConversationTags.IMAGE_VIEWER))
            }
            assertEquals("uploads", emptyList<String>(), relay.uploads(garbage))
        }
    }

    private companion object {
        const val PHOTO = "m-photo"
        const val UNDECODABLE = "m-undecodable"
        const val UNDECRYPTABLE = "m-undecryptable"
        const val ATTACHMENT_ID = "00000000-0000-4000-8000-0000000000e1"
        const val PINCH_START_PX = 40f

        /** Between mixed-height rows h40 and h41 (8:40 and 8:41). */
        val HISTORY_AT = ConversationFixture.at(8, 40) + 30_000L
    }
}
