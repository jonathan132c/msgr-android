package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.profile.AvatarBitmaps
import app.msgr.android.ui.conversation.rememberPeerAvatar
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.52-ANDROID: the conversation header starts from the decoded-avatar cache, so a peer whose picture is already
 * decoded (the chat list just drew it) never flashes initials first. `runtime = null` is the fixture: with no runtime
 * msgr.db's avatar-version flow never emits, so a picture at the first composition can only come from the cache seed.
 */
@RunWith(AndroidJUnit4::class)
class PeerAvatarSeedTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun coldCache() = AvatarBitmaps.cache.evictAll()

    @After
    fun dropCache() = AvatarBitmaps.cache.evictAll()

    @Test
    fun theHeaderStartsFromAnAlreadyDecodedPicture() {
        val decoded = ImageBitmap(EDGE, EDGE)
        AvatarBitmaps.cache.get(PEER, V1) { decoded }
        val firstFrames = mutableListOf<ImageBitmap?>()

        compose.setContent { firstFrames += rememberPeerAvatar(runtime = null, peerAci = PEER) }
        compose.waitForIdle()

        assertSame("avatar at the first composition: ${firstFrames.firstOrNull()}", decoded, firstFrames.first())
    }

    /**
     * The production shape (MSGR-11.52 review): ConversationRoute's `peerAci` comes from a flow collected with
     * `initial = null`, so the first composition has no peer and the seed must follow the peer once it arrives.
     */
    @Test
    fun theSeedFollowsAPeerThatArrivesAfterTheFirstComposition() {
        val decoded = ImageBitmap(EDGE, EDGE)
        AvatarBitmaps.cache.get(PEER, V1) { decoded }
        var peer by mutableStateOf<String?>(null)
        val frames = mutableListOf<Pair<String?, ImageBitmap?>>()

        compose.setContent {
            val current = peer
            frames += current to rememberPeerAvatar(runtime = null, peerAci = current)
        }
        compose.waitForIdle()
        compose.runOnIdle { peer = PEER }
        compose.waitForIdle()

        val firstWithPeer = frames.firstOrNull { it.first == PEER }
        assertSame("avatar at the first composition with the peer: $frames", decoded, firstWithPeer?.second)
    }

    @Test
    fun aPeerWithNothingCachedStillStartsAtInitials() {
        val firstFrames = mutableListOf<ImageBitmap?>()

        compose.setContent { firstFrames += rememberPeerAvatar(runtime = null, peerAci = PEER) }
        compose.waitForIdle()

        assertNull("avatar with an empty cache: ${firstFrames.firstOrNull()}", firstFrames.first())
    }

    private companion object {
        const val PEER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val V1 = 1_700_000_000_000L
        const val EDGE = 4
    }
}
