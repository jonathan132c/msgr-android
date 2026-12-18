package app.msgr.android.messaging

import android.app.Application
import app.msgr.android.BuildConfig
import app.msgr.android.db.MsgrDb
import app.msgr.android.notify.MessageSounds
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoryRefusal
import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.SettingKeys
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import app.msgr.core.stories.InMemoryStoryStore
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.159-ANDROID: populated race probes must never run in release, through the real settings and receiver
 * bindings. A plain Application avoids MsgrApp's startup jobs; only database collaborators are mocked, with story
 * writes recorded in memory. The release source set pins BuildConfig.DEBUG=false without changing production APIs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StoriesRaceProbeReleaseTest {
    private val followerJob = SupervisorJob()
    private val scope = CoroutineScope(followerJob + Dispatchers.Default)
    private val releaseFollower = CompletableDeferred<Unit>()
    private var previousSoundsOn = true

    @Before
    fun installProbes() {
        assertFalse("this regression must run against the release variant", BuildConfig.DEBUG)
        previousSoundsOn = MessageSounds.inAppSoundsOn()
        StoriesRaceProbe.beforeInsert = { error("release reached the debug-only insert probe") }
    }

    @After
    fun clearProbesAndStopFollowing() {
        releaseFollower.complete(Unit)
        StoriesRaceProbe.beforeFollow = null
        StoriesRaceProbe.beforeInsert = null
        runBlocking {
            try {
                withTimeout(RESTORE_SOUNDS_TIMEOUT_MS) {
                    MessageSounds.follow(MutableStateFlow(PrivacySettings(inAppSounds = previousSoundsOn)), scope)
                }
            } finally {
                withTimeout(STOP_FOLLOWERS_TIMEOUT_MS) { followerJob.cancelAndJoin() }
            }
        }
    }

    @Test
    fun `release follows stored Stories off and later writes without entering a suspending probe`() {
        val calls = AtomicInteger()
        StoriesRaceProbe.beforeFollow = {
            calls.incrementAndGet()
            releaseFollower.await()
        }
        val settings = Settings(MemorySettingsStorage(mapOf(SettingKeys.STORIES to "false")))

        val prefs =
            runBlocking {
                withTimeout(INITIAL_FOLLOW_TIMEOUT_MS) { followMessagingSettings(settings, scope, 1) { } }
            }

        assertFalse("Stories immediately after follow returns", prefs.stories())
        val sounds = checkNotNull(MessageSounds.followedInAppSounds) { "sounds follower missing" }
        for (on in listOf(true, false, true)) {
            runBlocking {
                settings.setInAppSounds(on)
                settings.setStories(on)
                withTimeout(STORIES_WRITE_TIMEOUT_MS) { prefs.awaitStories(on) }
                withTimeout(SOUNDS_WRITE_TIMEOUT_MS) { sounds.first { it == on } }
            }
            assertEquals("Stories after writing $on", on, prefs.stories())
            assertEquals("sounds after writing $on", on, MessageSounds.inAppSoundsOn())
        }
        assertEquals("calls to the installed follower probe", 0, calls.get())
    }

    @Test
    fun `release stores a live story once without entering the throwing insert probe`() {
        val fixture = ReceiveFixture()

        val result = fixture.receive()

        assertEquals("receive result", ReceiveResult.StoryStored(PEER, STORY.timestamp), result)
        assertEquals("insert calls", 1, fixture.inserts)
        assertEquals("stored row", listOf(EXPECTED), fixture.rows.all())
    }

    @Test
    fun `release still refuses a duplicate without replacing its row`() {
        val fixture = ReceiveFixture()
        val existing = EXPECTED.copy(viewed = true)
        fixture.rows.insert(existing)

        val result = fixture.receive()

        assertEquals("duplicate result", ReceiveResult.StoryDropped(StoryRefusal.Duplicate), result)
        assertEquals("insert calls", 1, fixture.inserts)
        assertEquals("original row retained", listOf(existing), fixture.rows.all())
    }

    @Test
    fun `release propagates the original store failure without entering the insert probe`() {
        val fixture = ReceiveFixture()
        val failure = IllegalStateException("injected store failure")
        fixture.insertFailure = failure

        val thrown = assertThrows(IllegalStateException::class.java) { fixture.receive() }

        assertSame("the database hop must not wrap the store failure", failure, thrown)
        assertEquals("insert calls", 1, fixture.inserts)
        assertEquals("no row on failure", emptyList<StoredStory>(), fixture.rows.all())
    }

    @Test
    fun `release removes a live story when Stories turns off during its insert`() {
        val fixture = ReceiveFixture()
        fixture.afterInsert = { fixture.storiesOn = false }

        val result = fixture.receive()

        assertEquals("post-insert switch check", ReceiveResult.StoryDropped(StoryRefusal.SettingOff), result)
        assertEquals("the story reached the insert", 1, fixture.inserts)
        Mockito.verify(fixture.db.stories).delete(PEER, STORY.timestamp)
        assertEquals("the explicit off removed the live story", emptyList<StoredStory>(), fixture.rows.all())
    }

    /** The DAO's blocking methods run through the production hop; its table lives only in memory for this test. */
    private class ReceiveFixture {
        val db: MsgrDb = mock(MsgrDb::class.java, RETURNS_DEEP_STUBS)
        val rows = InMemoryStoryStore()
        var inserts = 0
        var insertFailure: IllegalStateException? = null
        var afterInsert: () -> Unit = {}

        @Volatile
        var storiesOn = true

        private val messages = mock(MessageStore::class.java)
        private val caller = Thread.currentThread()

        init {
            Mockito.`when`(messages.findDirectConversation(PEER)).thenReturn(
                ConversationRow(id = "direct", peerAci = PEER, title = "Mara"),
            )
            Mockito.`when`(db.stories.insert(EXPECTED)).thenAnswer {
                assertNotSame("the store must still hop off the receiving thread", caller, Thread.currentThread())
                inserts++
                insertFailure?.let { throw it }
                rows.insert(EXPECTED).also { afterInsert() }
            }
            Mockito.`when`(db.stories.delete(PEER, STORY.timestamp)).thenAnswer {
                rows.delete(PEER, STORY.timestamp)
            }
        }

        private val receiver = storyReceiver(db, messages) { storiesOn }

        fun receive(): ReceiveResult = receiver.onStory(PEER, STORY, NOW)
    }

    /** Re-emits stored rows on writes like SettingsDao, without opening SQLCipher or starting MsgrApp. */
    private class MemorySettingsStorage(
        initial: Map<String, String?>,
    ) : SettingsStorage {
        override val values = MutableStateFlow(initial)

        override suspend fun put(
            key: String,
            value: String,
        ) = values.update { it + (key to value) }
    }

    private companion object {
        const val INITIAL_FOLLOW_TIMEOUT_MS = 5_000L
        const val STORIES_WRITE_TIMEOUT_MS = 5_000L
        const val SOUNDS_WRITE_TIMEOUT_MS = 5_000L
        const val RESTORE_SOUNDS_TIMEOUT_MS = 5_000L
        const val STOP_FOLLOWERS_TIMEOUT_MS = 5_000L
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val NOW = 20_000_000L
        val STORY =
            Content.Story(
                timestamp = 10_000_000L,
                text = StoryText("Rally at noon", "#3E6B14", StoryFont.Display),
            )
        val EXPECTED = StoredStory.of(PEER, STORY, NOW)
    }
}
