package app.msgr.android

import android.content.Intent
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.share.PendingShare
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.share.ShareTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-28.3-ANDROID AC1, end to end through the production manifest, MainActivity, the shell's picker, the
 * conversation route and the app's real encrypted send — nothing hand-built but the relay. Each share intent is first
 * resolved by the package manager to MainActivity through the new ACTION_SEND filters (red before them); text, a URL
 * and a photo are then handed, implicit, to the REAL system share sheet, where msgr is chosen ([ShareSheet.choose]):
 *
 * - shared text and a shared URL each open the picker (measured, non-empty bounds; blocked chats and unanswered
 *   requests are not offered), the pick lands the exact string in Mara's composer, Send delivers it as an ordinary
 *   Signal message the peer decrypts to the same text, and the relay never sees it in plaintext;
 * - a gallery photo opens the picker, the pick shows it decoded in the attachment preview sheet, Send uploads only
 *   ciphertext (no JPEG, no slice of the original on the wire) and delivers an encrypted attachment whose pointer the
 *   peer decrypts to a JPEG — re-encoded, so the original's bytes (and its GPS tag) are gone;
 * - Cancel drops the share: no conversation opens and nothing is left waiting.
 */
@RunWith(AndroidJUnit4::class)
class ShareFlowTest {
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val photo = GalleryPhotoRule(testAsset(GPS_TAGGED_ASSET))
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(InAppBannerRule())
            .around(FreshShareRule())
            .around(photo)
            .around(compose)

    @Test
    fun sharedTextArrivesInTheChosenComposerAndSendsEncrypted() {
        shareTextAndSend(uniqueText("shared text"))
    }

    @Test
    fun aSharedUrlArrivesInTheChosenComposerAndSendsEncrypted() {
        shareTextAndSend("https://example.test/${uniqueText("article")}")
    }

    @Test
    fun aSharedPhotoOpensTheAttachmentSheetAndSendsAsAnEncryptedAttachment() {
        seedChats()
        val original = testAsset(GPS_TAGGED_ASSET)
        ShareSheet.choose(implicit(shareImageIntent(photo.uri))).use {
            pick()
            // The photo arrives in the preview sheet decoded (its Image node exists only once the bitmap decoded).
            val inSheet = hasAnyAncestor(hasTestTag(ConversationTags.PICKED_SHEET))
            val photoLabel = targetContext().getString(R.string.conversation_photo)
            compose.awaitNode(hasContentDescription(photoLabel) and inSheet)
            assertEquals("composer text with a shared photo", "", compose.composerText().orEmpty())

            val send = targetContext().getString(R.string.conversation_send)
            compose.onNode(hasText(send) and hasClickAction() and inSheet).performClick()

            compose.waitUntil(SEND_TIMEOUT_MS) { relay.opened().any { it is Content.Attachment } }
            val pointer = relay.opened().filterIsInstance<Content.Attachment>().single().attachments.single()
            assertEquals("pointer content type", "image/jpeg", pointer.contentType)
            val blob = checkNotNull(relay.blobs[pointer.attachmentId]) { "no blob uploaded for the pointer" }
            assertFalse("the uploaded blob is a plaintext JPEG", blob.isJpeg())
            val carrying = relay.carrying(probeOf(original))
            assertTrue("requests carrying the original photo: $carrying", carrying.isEmpty())
            val delivered = openBlob(blob, pointer)
            assertTrue("the peer's decrypted attachment is not a JPEG", delivered.isJpeg())
            assertFalse("the original bytes were sent unsanitized", delivered.contentEquals(original))
            assertNull("share left waiting", PendingShare.share.value)
        }
    }

    @Test
    fun cancellingThePickerDropsTheShareAndOpensNothing() {
        seedChats()
        ActivityScenario.launch<MainActivity>(shareTextIntent(uniqueText("never sent"))).use {
            compose.awaitNode(hasTestTag(ShareTags.PICKER))
            compose.onNode(hasTestTag(ShareTags.CANCEL)).performClick()

            compose.awaitNoNode(hasTestTag(ShareTags.PICKER))
            assertNull("share after Cancel", PendingShare.share.value)
            compose.awaitNode(chatRow(MARA))
            val composers = compose.onAllNodes(hasTestTag(ConversationTags.COMPOSER_FIELD)).fetchSemanticsNodes()
            assertTrue("a conversation opened", composers.isEmpty())
        }
    }

    private fun shareTextAndSend(shared: String) {
        seedChats()
        ShareSheet.choose(implicit(shareTextIntent(shared))).use {
            pick()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.composerText() == shared }
            assertEquals("composer text", shared, compose.composerText())

            val send = targetContext().getString(R.string.conversation_send)
            compose.onNode(hasContentDescription(send) and hasClickAction()).performClick()

            compose.waitUntil(SEND_TIMEOUT_MS) { relay.opened().any { it is Content.Text && it.body == shared } }
            val leaked = relay.mailbox.received.filter { shared in it }
            assertTrue("shared text on the relay in plaintext: $leaked", leaked.isEmpty())
            assertNull("share left waiting", PendingShare.share.value)
        }
    }

    /** Waits for the picker, checks what it offers by its measured layout, and picks Mara. */
    private fun pick() {
        compose.awaitNode(hasTestTag(ShareTags.PICKER))
        compose.awaitNode(hasTestTag(ShareTags.row(MARA)))
        val bounds = compose.onNode(hasTestTag(ShareTags.PICKER)).fetchSemanticsNode().boundsInRoot
        assertTrue("picker bounds $bounds", bounds.width > 0f && bounds.height > 0f)
        val row = compose.onNode(hasTestTag(ShareTags.row(MARA))).fetchSemanticsNode().boundsInRoot
        assertTrue("Mara's row $row inside the picker $bounds", bounds.contains(row.center))
        listOf(BLOCKED, REQUEST).forEach { id ->
            val offered = compose.onAllNodes(hasTestTag(ShareTags.row(id))).fetchSemanticsNodes()
            assertTrue("$id offered", offered.isEmpty())
        }
        // Settle the launch's pre-key pool generation (it shares the protocol lock) BEFORE the content reaches the
        // composer: shared text starts a typing send to Mara, and both behind one lock outlast a single bounded wait.
        relay.mailbox.awaitSharePreKeyRefresh()
        compose.onNode(hasTestTag(ShareTags.row(MARA))).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
    }

    /** The resolved share as the sending app hands it to the system share sheet: no package, no component. */
    private fun implicit(resolved: Intent): Intent = Intent(resolved).setComponent(null).setPackage(null)

    private fun seedChats() {
        seedDirectChat(MARA, mara, "Mara Okafor")
        val direct = ConversationRow(id = BLOCKED, kind = ConversationKind.Direct)
        seedConversations(
            direct.copy(peerAci = Peer().aci, title = "Blocked", blocked = true),
            direct.copy(id = REQUEST, peerAci = Peer().aci, title = "Stranger", request = true),
        )
    }

    private companion object {
        const val MARA = "c-mara"
        const val BLOCKED = "c-blocked"
        const val REQUEST = "c-request"

        /** A first send builds a PQXDH session and, for a photo, re-encodes, encrypts and uploads it. */
        const val SEND_TIMEOUT_MS = 30_000L
    }
}
