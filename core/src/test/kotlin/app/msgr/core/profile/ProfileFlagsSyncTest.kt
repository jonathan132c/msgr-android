package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * MSGR-33.6-ANDROID: where a peer's profile is fetched and stored, its flag is opened and stored too
 * ([ProfileSync.fetchContact]) — true, false, or null for absent/unreadable. The distinction that matters is a DOWNLOAD
 * failure (nothing was learned: the stored flag stays) versus a DECRYPT failure (the relay served something this key
 * does not open: the flag is cleared, so a stale dot never outlives it).
 */
class ProfileFlagsSyncTest {
    private val server = FakeProfileServer()
    private val aStore = InMemoryProfileStore()
    private val bStore = InMemoryProfileStore()
    private val log = EventLog()
    private val publisherA =
        ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), aStore, A)
    private val bSync =
        ProfileSync(DefaultProfileClient(server.transport(B), B), bStore, server.blobs(), NoAvatars(), { T0 }, log)

    init {
        check(publisherA.publish("Ada Lovelace", "", AvatarChange.Keep) == PublishResult.Published)
        bStore.setContactProfileKey(A, aStore.selfProfileKey())
    }

    private fun stored(): Boolean? = bStore.contact(A)?.screenshotsAllowed

    @Test
    fun `a served flag of true is stored true and false is stored false`() {
        assertEquals(PublishResult.Published, publisherA.publishFlags(true), "A publishes allowed")
        assertEquals(ProfileSyncResult.Updated, bSync.fetchContact(A), "fetch of true")
        assertEquals(true, stored(), "stored after true")

        assertEquals(PublishResult.Published, publisherA.publishFlags(false), "A publishes blocked")
        assertEquals(ProfileSyncResult.Updated, bSync.fetchContact(A), "fetch of false")
        assertEquals(false, stored(), "stored after false")
        assertTrue("profile_flags_undecryptable" !in log.events, "events ${log.events}")
    }

    @Test
    fun `a profile with no flags field stores none and logs nothing`() {
        assertEquals(ProfileSyncResult.Updated, bSync.fetchContact(A), "fetch")

        assertEquals(null, stored(), "absent flag")
        assertEquals(emptyList<String>(), log.events, "an absent flags field must log nothing")
    }

    @Test
    fun `a stored true is cleared by a later fetch whose flags are absent`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)
        assertEquals(true, stored(), "precondition")

        server.flags.remove(A)
        bSync.fetchContact(A)

        assertEquals(null, stored(), "stale true after the relay dropped the flags")
    }

    @Test
    fun `a stored true is cleared by a later fetch whose flags are tampered, and the event is logged`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)
        val tampered = ProfileFlags.seal(aStore.selfProfileKey(), true)
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()

        server.flags[A] = Base64.getEncoder().encodeToString(tampered)
        val result = bSync.fetchContact(A)

        assertEquals(ProfileSyncResult.Updated, result, "a tampered flag must not fail the profile fetch")
        assertEquals(null, stored(), "stale true after an unreadable flag")
        assertEquals(1, log.events.count { it == "profile_flags_undecryptable" }, "events ${log.events}")
    }

    @Test
    fun `malformed base64 in the flags field clears the flag and still stores the name`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)

        server.flags[A] = "!!not base64"
        val result = bSync.fetchContact(A)

        assertEquals(ProfileSyncResult.Updated, result, "malformed flags hid the name")
        assertEquals("Ada Lovelace", bStore.contact(A)?.name, "name")
        assertEquals(null, stored(), "flag after malformed base64")
        assertTrue("profile_flags_undecryptable" in log.events, "events ${log.events}")
    }

    @Test
    fun `a download failure keeps the stored flag, a decrypt failure clears it`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)

        server.getStatus = 503
        val failed = bSync.fetchContact(A)

        assertEquals(ProfileSyncResult.Failed(ProfileFailure.Rejected(503)), failed, "fetch during the outage")
        assertEquals(true, stored(), "a failed download changed the stored flag")
        assertTrue("profile_fetch_failed" in log.events, "events ${log.events}")
        assertFalse("profile_flags_undecryptable" in log.events, "a download failure is not a decrypt failure")

        server.getStatus = null
        server.flags[A] = "AAAA"
        bSync.fetchContact(A)

        assertEquals(null, stored(), "a decrypt failure kept the stored flag")
    }

    @Test
    fun `a 404 keeps the stored flag`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)

        server.profiles.remove(A)
        val result = bSync.fetchContact(A)

        assertEquals(ProfileSyncResult.NotFound, result, "fetch of a vanished profile")
        assertEquals(true, stored(), "a 404 changed the stored flag")
    }

    @Test
    fun `a wrong or rotated key clears the flag even though the name cannot be opened`() {
        publisherA.publishFlags(true)
        bSync.fetchContact(A)
        assertEquals(true, stored(), "precondition")

        bStore.setContactProfileKey(A, ProfileKey.generate())
        val result = bSync.fetchContact(A)

        assertEquals(ProfileSyncResult.Undecryptable, result, "fetch with a rotated key")
        assertEquals(null, stored(), "the old key's true survived a key that opens nothing")
        assertTrue("profile_flags_undecryptable" in log.events, "events ${log.events}")
    }

    @Test
    fun `a contact with no stored key stores no flag`() {
        publisherA.publishFlags(true)
        val noKey = InMemoryProfileStore()
        val sync =
            ProfileSync(DefaultProfileClient(server.transport(B), B), noKey, server.blobs(), NoAvatars(), { T0 }, log)

        assertEquals(ProfileSyncResult.Undecryptable, sync.fetchContact(A), "fetch with no key")
        assertEquals(null, noKey.contact(A)?.screenshotsAllowed, "a flag without a key")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
