package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.AvatarBitmaps
import app.msgr.android.ui.chatlist.ChatListRoute
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.ProfileCipher
import app.msgr.core.profile.ProfileDecrypt
import app.msgr.core.profile.ProfileFlags
import app.msgr.core.profile.ProfileSyncResult
import app.msgr.core.profile.PublishResult
import app.msgr.core.profile.StoredAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.Base64

/**
 * MSGR-2.14-ANDROID AC1 and AC2, a driven two-client flow against a local relay ([ProfileRelayRule]): client A is
 * :core's ProfilePublisher in a second identity over HTTPS; client B is this app — its own msgr.db, messaging runtime,
 * EncryptedAvatarStore and screens — holding A's shared profile key. B opening the conversation is the fetch; A's
 * picture then shows in the conversation header AND the chat list. A changes the picture; once B's last fetch is an hour
 * old, B's next open refetches and the decrypted file and the decoded picture are A's new one. The upload direction
 * is driven from the app too: its own ProfileRuntime.publish over MsgrHttp/MsgrBlobs reaches the relay as ciphertext,
 * and A then fetches the app's picture and its change. AC3's route-level
 * placeholders (no key, no picture, a file that is gone) are here too; [ProfileAvatarScreenTest] covers the screens.
 */
@RunWith(AndroidJUnit4::class)
class ProfilePictureFlowTest {
    private val relay = ProfileRelayRule()
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(relay)
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(FreshAvatarsRule())
            .around(compose)

    private val ada = ProfileClientA(relay, ADA)
    private var conversationId = ""
    private var onList by mutableStateOf(false)

    @Before
    fun seedConversation() {
        conversationId = runBlocking { conversationDao().createOrOpenDirect(ADA) }
    }

    /** A's key reached B (as it does inside A's first message); B stores it, nothing else yet. */
    private fun shareAdasKey() {
        assertTrue("B stored A's key as new", onMsgrDb { it.profiles.setContactProfileKey(ADA, ada.profileKey) })
    }

    private fun show() {
        compose.setContent {
            MsgrTheme {
                if (onList) {
                    ChatListRoute(onOpenConversation = {}, onOpenRequests = {})
                } else {
                    ConversationRoute(
                        conversationId = conversationId,
                        lifecycle = ProcessLifecycleOwner.get().lifecycle,
                        onBack = {},
                    )
                }
            }
        }
    }

    private fun showList(list: Boolean) {
        compose.runOnIdle { onList = list }
    }

    /** The decoded picture the header and chat list currently draw for A's fetched version, or null. */
    private fun decodedPixel(): Int? {
        val version = onMsgrDb { it.profiles.contact(ADA)?.fetchedAt } ?: return null
        val bitmap = AvatarBitmaps.cache.peek(ADA, version) ?: return null
        return bitmap.asAndroidBitmap().getPixel(bitmap.width / 2, bitmap.height / 2)
    }

    @Test
    fun adasPictureShowsInTheConversationHeaderAndTheChatList() {
        assertEquals("A's publish", PublishResult.Published, ada.publish(AvatarChange.Set(AVATAR_V1)))
        shareAdasKey()
        show()

        compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR_PHOTO))
        compose.tagged(ConversationTags.HEADER_AVATAR_INITIALS).assertDoesNotExist()
        assertArrayEquals("B's decrypted avatar", AVATAR_V1, storedAvatar(ADA))
        assertTrue("B never fetched A's profile", relay.profileGets(ADA) >= 1)
        val probe = AVATAR_V1.copyOfRange(AVATAR_V1.size / 2, AVATAR_V1.size / 2 + PROBE_BYTES)
        assertTrue("the relay holds avatar plaintext", relay.objects.values.none { it.containsSequence(probe) })

        showList(true)
        compose.awaitUnmerged(hasTestTag(ChatListTags.avatarPhoto(conversationId)))
        compose.tagged(ChatListTags.avatarInitials(conversationId)).assertDoesNotExist()
    }

    @Test
    fun adasChangedPictureReachesBOnTheNextFetch() {
        ada.publish(AvatarChange.Set(AVATAR_V1))
        shareAdasKey()
        show()
        compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR_PHOTO))
        assertArrayEquals("B's avatar before the change", AVATAR_V1, storedAvatar(ADA))

        assertEquals("A's change", PublishResult.Published, ada.publish(AvatarChange.Set(AVATAR_V2)))
        val getsBefore = relay.profileGets(ADA)
        // B's last fetch is now over an hour old: the next open is "the next profile fetch".
        onMsgrDb {
            val contact = checkNotNull(it.profiles.contact(ADA))
            val aged = System.currentTimeMillis() - 2 * HOUR_MS
            it.profiles.setContactProfile(ADA, checkNotNull(contact.name), contact.about, contact.storedAvatar, aged)
        }
        showList(true)
        compose.awaitUnmerged(hasTestTag(ChatListTags.avatarPhoto(conversationId)))
        showList(false)

        compose.waitUntil(FETCH_TIMEOUT_MS) { storedAvatar(ADA)?.contentEquals(AVATAR_V2) == true }
        assertTrue("B did not refetch", relay.profileGets(ADA) > getsBefore)
        compose.waitUntil(FETCH_TIMEOUT_MS) { decodedPixel()?.let(::isBlue) == true }
        compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR_PHOTO))
        showList(true)
        compose.awaitUnmerged(hasTestTag(ChatListTags.avatarPhoto(conversationId)))
    }

    /**
     * The other direction: THIS app sets, then changes, its own picture through ProfileRuntime.publish — the call
     * Settings → Profile's Save makes — over its real MsgrHttp/MsgrBlobs wiring and its seeded device credential. The
     * relay must receive the upload-url POST, the ciphertext-only blob PUT and PUT /v1/profile naming that object, and A
     * (a second client holding the key the app shares) must then fetch the new picture, and after the change the new one.
     */
    @Test
    fun theAppsOwnPictureAndItsChangeReachTheRelayAndAnotherClient() {
        val app = checkNotNull(runBlocking { Messaging.get(targetContext()) }) { "no messaging runtime" }
        val appKey = onMsgrDb { it.profiles.selfProfileKey() }

        val firstKey = publishFromApp(app, AVATAR_V1)
        val (fetched, picture) = ada.fetchAvatarOf(SERVED_ACI, appKey)
        assertEquals("A's fetch of the app's profile", ProfileSyncResult.Updated, fetched)
        assertArrayEquals("A's decrypted picture of the app's account", AVATAR_V1, picture)

        val changedKey = publishFromApp(app, AVATAR_V2)
        assertNotEquals("a changed picture is a new object", firstKey, changedKey)
        val (refetched, changed) = ada.fetchAvatarOf(SERVED_ACI, appKey)
        assertEquals("A's refetch", ProfileSyncResult.Updated, refetched)
        assertArrayEquals("A's picture after the app's change", AVATAR_V2, changed)
    }

    /**
     * Publishes [jpeg] as the app's own picture and checks the three requests it sent, in order; returns the avatarKey
     * PUT /v1/profile claimed.
     */
    private fun publishFromApp(
        app: MessagingRuntime,
        jpeg: ByteArray,
    ): String {
        val before = relay.seen.size
        val result = runBlocking(Dispatchers.IO) { app.profiles.publish(SELF_NAME, "", AvatarChange.Set(jpeg)) }
        assertEquals("the app's publish", PublishResult.Published, result)
        // Other runtime traffic (discoverability, blocks) may interleave; only the profile routes are this publish.
        val sent =
            relay.seen.drop(before).filter {
                it.path == UPLOAD_URL_PATH || it.path == PROFILE_PATH || it.path.startsWith(BLOBS_PATH)
            }
        assertEquals("the app's requests", listOf("POST", "PUT", "PUT"), sent.map { it.method })
        val (slot, blob, profile) = sent
        assertEquals("first the upload slot", UPLOAD_URL_PATH, slot.path)
        assertTrue("then the object, got ${blob.path}", blob.path.startsWith("$BLOBS_PATH$AVATARS/$SERVED_ACI/"))
        assertEquals("then the profile", PROFILE_PATH, profile.path)

        assertTrue("the upload slot carries the app's credential", slot.authorization?.startsWith("Basic ") == true)
        val length = JSONObject(String(slot.body)).getLong("contentLength")
        assertEquals("the slot is asked for the ciphertext's length", blob.body.size.toLong(), length)

        assertNull("the object store never sees msgr's credential", blob.authorization)
        assertNull("no unsigned Content-Type on the object PUT", blob.contentType)
        assertEquals("the object PUT's Content-Length", length.toString(), blob.contentLength)
        val probe = jpeg.copyOfRange(jpeg.size / 2, jpeg.size / 2 + PROBE_BYTES)
        assertFalse("the object holds picture plaintext", blob.body.containsSequence(probe))
        val opened = ProfileCipher.decryptAvatar(onMsgrDb { it.profiles.selfProfileKey() }, SERVED_ACI, blob.body)
        assertArrayEquals("the object opens to the picture", jpeg, (opened as? ProfileDecrypt.Bytes)?.bytes)

        val body = JSONObject(String(profile.body))
        // MSGR-33.6: the app is the account's primary device, so its PUT also carries the sealed screenshot flag.
        assertEquals(
            "PUT /v1/profile's fields (no number)",
            setOf("nameCiphertext", "aboutCiphertext", "avatarKey", "flagsCiphertext"),
            body.keys().asSequence().toSet(),
        )
        val flags = Base64.getDecoder().decode(body.getString("flagsCiphertext"))
        assertNotNull(
            "the flag opens under the app's profile key",
            ProfileFlags.open(onMsgrDb { it.profiles.selfProfileKey() }, flags),
        )
        val avatarKey = body.getString("avatarKey")
        assertEquals("PUT /v1/profile names the uploaded object", blob.path.removePrefix(BLOBS_PATH), avatarKey)
        assertArrayEquals("the app's own cached picture", jpeg, storedAvatar(SERVED_ACI))
        return avatarKey
    }

    @Test
    fun aContactWhoseKeyIsNotSharedShowsInitialsAndIsNeverFetched() {
        ada.publish(AvatarChange.Set(AVATAR_V1))
        onMsgrDb { it.profiles.recordUsername(ADA, "ada.07") }
        show()

        compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR_INITIALS))
        compose.tagged(ConversationTags.HEADER_AVATAR_PHOTO).assertDoesNotExist()
        assertEquals("fetches without a key", 0, relay.profileGets(ADA))
    }

    @Test
    fun aContactWithNoPictureShowsInitialsInTheHeaderAndTheChatListWithoutError() {
        ada.publish(AvatarChange.Remove)
        shareAdasKey()
        show()

        compose.waitUntil(FETCH_TIMEOUT_MS) { onMsgrDb { it.profiles.contact(ADA)?.fetchedAt } != null }
        compose.awaitUnmerged(hasTestTag(ConversationTags.HEADER_AVATAR_INITIALS))
        compose.tagged(ConversationTags.HEADER_AVATAR_PHOTO).assertDoesNotExist()
        compose.tagged(ConversationTags.ROOT).assertExists()
        showList(true)
        compose.awaitUnmerged(hasTestTag(ChatListTags.avatarInitials(conversationId)))
        compose.tagged(ChatListTags.avatarPhoto(conversationId)).assertDoesNotExist()
    }

    @Test
    fun aRecordedAvatarWhoseFileIsGoneShowsInitialsBesideAContactWhosePictureLoads() {
        val now = System.currentTimeMillis()
        val graceId = runBlocking { conversationDao().createOrOpenDirect(GRACE) }
        onMsgrDb {
            it.profiles.setContactProfileKey(ADA, ada.profileKey)
            // Fresh (not due), and naming a file EncryptedAvatarStore no longer has.
            it.profiles.setContactProfile(ADA, ClientName.ADA, null, StoredAvatar(ADA), now)
            it.profiles.setContactProfileKey(GRACE, ada.profileKey)
            val graces = StoredAvatar(cacheAvatar(GRACE, AVATAR_V2))
            it.profiles.setContactProfile(GRACE, ClientName.GRACE, null, graces, now)
        }
        onList = true
        show()

        // Grace's picture is the signal that the composed rows decoded their peers' files (each row decodes its own);
        // Ada's names a file that is gone, which yields nothing and caches nothing, so her tile stays initials.
        compose.awaitUnmerged(hasTestTag(ChatListTags.avatarPhoto(graceId)))
        compose.tagged(ChatListTags.avatarInitials(conversationId)).assertExists()
        compose.tagged(ChatListTags.avatarPhoto(conversationId)).assertDoesNotExist()
        assertEquals("fetches of fresh profiles", 0, relay.profileGets(ADA) + relay.profileGets(GRACE))
    }

    private fun isBlue(pixel: Int): Boolean {
        val red = (pixel shr RED_SHIFT) and CHANNEL
        val blue = pixel and CHANNEL
        return blue > red + COLOR_MARGIN
    }

    private object ClientName {
        const val ADA = "Ada Lovelace"
        const val GRACE = "Grace Hopper"
    }

    private companion object {
        const val ADA = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val GRACE = "9d8c7b6a-5f4e-4d3c-8b2a-1f0e9d8c7b6a"
        const val FETCH_TIMEOUT_MS = 20_000L
        const val PROBE_BYTES = 32
        const val SELF_NAME = "Sam Okafor"
        const val UPLOAD_URL_PATH = "/v1/profile/avatar/upload-url"
        const val PROFILE_PATH = "/v1/profile"
        const val BLOBS_PATH = "/blobs/"
        const val AVATARS = "avatars"
        const val RED_SHIFT = 16
        const val CHANNEL = 0xff
        const val COLOR_MARGIN = 100
    }
}
