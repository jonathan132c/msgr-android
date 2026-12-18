package app.msgr.core.profile

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.8-ANDROID AC1 end to end over [FakeProfileServer]: device A publishes its profile, device B fetches it. B
 * without A's profile key — or with a wrong one — cannot decrypt and keeps the username / number fallback title; B
 * holding the key shows the name (and caches the avatar).
 */
class ProfileSyncTest {
    private val server = FakeProfileServer()
    private val aStore = InMemoryProfileStore()
    private val bStore = InMemoryProfileStore()
    private val bAvatars = MemoryAvatars()

    /** Avatars in memory, as :app's EncryptedFile cache. */
    private class MemoryAvatars : AvatarCache {
        val stored = mutableMapOf<String, ByteArray>()

        override fun put(
            aci: String,
            jpeg: ByteArray,
        ): String {
            stored[aci] = jpeg
            return "avatars/$aci"
        }

        override fun delete(aci: String) {
            stored.remove(aci)
        }

        override fun contains(aci: String): Boolean = aci in stored
    }

    private fun publishA(avatar: AvatarChange = AvatarChange.Keep): PublishResult = ProfilePublisher(
        DefaultProfileClient(server.transport(A), A),
        server.blobs(),
        aStore,
        A,
        { null },
    ).publish("Ada Lovelace", "Analytical engines", avatar)

    private fun bSync(): ProfileSync {
        val client = DefaultProfileClient(server.transport(B), B)
        return ProfileSync(client, bStore, server.blobs(), bAvatars, { T0 })
    }

    @Test
    fun `B without the profile key cannot decrypt and shows the username, then Unknown, never the number`() {
        assertEquals(PublishResult.Published, publishA(), "A's publish")
        bStore.recordUsername(A, "ada.07")

        val result = bSync().fetchContact(A)

        assertEquals(ProfileSyncResult.Undecryptable, result, "fetch without a key -> $result")
        assertNull(bStore.contact(A)?.name, "B stored a name it could not have read")
        assertEquals("ada.07", bStore.contact(A)?.title, "B's title with a username")
        val numberOnly = InMemoryProfileStore().also { it.recordDiscovered(A, "+15555550100", null, T0) }
        // MSGR-18.4-ANDROID: an ACI or phone number is never shown.
        assertEquals(ContactTitle.UNKNOWN, numberOnly.contact(A)?.title, "title with only a discovered number")
    }

    @Test
    fun `B with a wrong key stores nothing and keeps the fallback`() {
        publishA()
        bStore.recordUsername(A, "ada.07")
        bStore.setContactProfileKey(A, ProfileKey.generate())

        val result = bSync().fetchContact(A)

        assertEquals(ProfileSyncResult.Undecryptable, result, "fetch with a wrong key -> $result")
        assertEquals("ada.07", bStore.contact(A)?.title, "B's title")
    }

    @Test
    fun `B holding A's key shows the name and caches the decrypted avatar`() {
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 2, 3, 0xff.toByte(), 0xd9.toByte())
        assertEquals(PublishResult.Published, publishA(AvatarChange.Set(jpeg)), "A's publish")
        bStore.recordUsername(A, "ada.07")
        bStore.setContactProfileKey(A, aStore.selfProfileKey())

        val result = bSync().fetchContact(A)

        assertEquals(ProfileSyncResult.Updated, result, "fetch with the key -> $result")
        val contact = checkNotNull(bStore.contact(A))
        assertEquals("Ada Lovelace", contact.title, "B's title")
        assertEquals("Analytical engines", contact.about, "B's about")
        assertArrayEquals(jpeg, bAvatars.stored[A], "B's cached avatar")
        assertEquals(T0, bStore.fetchedAt[A], "fetched at")
    }

    @Test
    fun `A's published body holds only ciphertext, never the name, about text or a number`() {
        publishA(AvatarChange.Set(byteArrayOf(9, 9, 9)))

        val put = server.calls.single { it.request.path == "/profile" }.request
        val body = checkNotNull(put.jsonBody)
        val keys = (Json.parseToJsonElement(body) as JsonObject).keys
        assertEquals(setOf("nameCiphertext", "aboutCiphertext", "avatarKey"), keys, "PUT /profile keys")
        // Long tokens only: a short one could occur in base64 ciphertext by chance.
        listOf("Lovelace", "Analytical engines", "number").forEach { assertTrue(it !in body, "body carries '$it'") }
        assertTrue(server.objects.values.none { it.contentEquals(byteArrayOf(9, 9, 9)) }, "avatar stored in plaintext")
        val record = aStore.selfProfile()
        assertEquals(SelfProfile("Ada Lovelace", "Analytical engines", record?.avatarKey), record, "A's record")
    }

    @Test
    fun `a contact with no profile is NotFound and nothing changes`() {
        bStore.setContactProfileKey(A, ProfileKey.generate())

        val result = bSync().fetchContact(A)

        assertEquals(ProfileSyncResult.NotFound, result, "fetch of a missing profile -> $result")
        assertNull(bStore.contact(A)?.name, "name")
    }

    @Test
    fun `keeping the avatar republishes the same key and removing it drops it`() {
        publishA(AvatarChange.Set(byteArrayOf(1)))
        val first = aStore.selfProfile()?.avatarKey

        publishA(AvatarChange.Keep)
        val kept = aStore.selfProfile()?.avatarKey
        publishA(AvatarChange.Remove)

        assertTrue(first != null && first == kept, "kept avatar key $kept, first $first")
        assertNull(aStore.selfProfile()?.avatarKey, "removed avatar key")
        assertTrue("avatarKey" !in checkNotNull(server.profiles[A]), "last PUT ${server.profiles[A]}")
    }

    @Test
    fun `an over-long name is refused before any request`() {
        val result =
            ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), aStore, A, { null })
                .publish("x".repeat(129), "")

        assertEquals(PublishResult.TooLong(ProfileField.Name), result, "publish -> $result")
        assertTrue(server.calls.isEmpty(), "requests ${server.calls}")
    }

    @Test
    fun `the key share asks once until a send succeeds`() {
        val share = StoreProfileKeyShare(aStore)

        assertEquals(aStore.selfProfileKey(), share.keyFor(B), "first send")
        assertEquals(aStore.selfProfileKey(), share.keyFor(B), "retry before success")
        share.shared(B)
        assertNull(share.keyFor(B), "after success")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
