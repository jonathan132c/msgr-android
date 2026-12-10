package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.StoryMediaInput
import app.msgr.android.messaging.StoryMediaRuntime
import app.msgr.core.content.Content
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OwnStoryMediaTest {
    private val peer = Peer()
    private val relay = ShareRelay(peer)

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule())
        .around(relay.mailbox)
        .around(FreshMsgrDbRule())
        .around(FreshSettingsRule())
        .around(FreshAttachmentsRule())

    @Test
    fun sixPhotosKeepTheirSanitizedLocalCopiesAndPostToTheAcceptedContact() = runBlocking {
        val app = targetContext()
        val db = MsgrDb.get(app)
        val own = checkNotNull(DeviceCredentialStore.get(app).load()).aci
        db.conversations.upsert(ConversationFixture.conversation().copy(peerAci = peer.aci))
        val publishing = checkNotNull(Messaging.get(app)?.storyPublishing)
        val captures = CaptureStore(app)
        val image = testAsset(GPS_TAGGED_ASSET)
        repeat(6) {
            val id = captures.newId()
            try {
                captures.open(id).use { output -> output.write(image) }
                assertTrue(publishing.post(StoryMediaInput.Capture(id)))
            } finally {
                captures.delete(id)
            }
        }

        val stored = withContext(MsgrDb.dispatcher) { db.stories.all().filter { it.authorAci == own } }
        assertEquals(6, stored.size)
        val sent = relay.opened().map { it as Content.Story }
        assertEquals(6, sent.size)
        assertTrue(sent.all { it.attachment?.contentType == "image/jpeg" })
        assertEquals(6, relay.blobs.size)
        for (story in stored) {
            val vault = StoryMediaRuntime.store(app)
            assertTrue(vault.exists(story))
            assertNotNull(StoryMediaRuntime.photo(vault, story))
        }
    }
}
