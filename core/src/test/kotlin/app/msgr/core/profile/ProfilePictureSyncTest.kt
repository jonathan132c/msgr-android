package app.msgr.core.profile

import app.msgr.core.log.Logger
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.14-ANDROID over [FakeProfileServer], two clients: A publishes and changes its picture through its own
 * [ProfilePublisher]; B holds A's key and fetches through [ProfileSync], asking [ProfileRefresh] at each "conversation
 * open" on a pinned clock — the trigger that did not exist before, when B fetched only on a changed key and so kept
 * A's first picture (or none) forever. Download failure and decrypt failure of an avatar are separate tests with
 * separate log events; both keep the picture B already had.
 */
class ProfilePictureSyncTest {
    private val server = FakeProfileServer()
    private val aStore = InMemoryProfileStore()
    private val bStore = InMemoryProfileStore()
    private val bAvatars = MemoryAvatars()
    private val bLog = RecordingLogger()
    private var now = T0

    private class MemoryAvatars : AvatarCache {
        val stored = mutableMapOf<String, ByteArray>()
        var puts = 0

        override fun put(
            aci: String,
            jpeg: ByteArray,
        ): String {
            puts++
            stored[aci] = jpeg
            return aci
        }

        override fun delete(aci: String) {
            stored.remove(aci)
        }

        override fun contains(aci: String): Boolean = aci in stored
    }

    private class RecordingLogger : Logger {
        val events = mutableListOf<String>()

        override fun info(
            tag: String,
            event: String,
        ) {
            events += event
        }

        override fun warn(
            tag: String,
            event: String,
        ) {
            events += event
        }

        override fun error(
            tag: String,
            event: String,
            throwable: Throwable,
        ) {
            events += event
        }
    }

    private fun publishA(avatar: AvatarChange): PublishResult = ProfilePublisher(
        DefaultProfileClient(server.transport(A), A),
        server.blobs(),
        aStore,
        A,
        { null },
    ).publish("Ada Lovelace", "Analytical engines", avatar)

    private val bSync =
        ProfileSync(DefaultProfileClient(server.transport(B), B), bStore, server.blobs(), bAvatars, { now }, bLog)

    /** B opens the conversation with A: the refresh rule decides, and a due profile is fetched. */
    private fun bOpensConversation(): ProfileSyncResult? = if (ProfileRefresh.isDue(bStore.contact(A), now)) {
        bSync.fetchContact(A)
    } else {
        null
    }

    /** A shares its key with B, and B fetches on the changed key — MSGR-2.8's only trigger. */
    private fun shareKeyWithB() {
        assertTrue(bStore.setContactProfileKey(A, aStore.selfProfileKey()), "B stored A's key as new")
        assertEquals(ProfileSyncResult.Updated, bSync.fetchContact(A), "B's key-share fetch")
    }

    @Test
    fun `A's changed picture reaches B on the conversation open after the refresh window`() {
        assertEquals(PublishResult.Published, publishA(AvatarChange.Set(JPEG_V1)), "A publishes v1")
        shareKeyWithB()
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B holds v1 after the key share")

        assertEquals(PublishResult.Published, publishA(AvatarChange.Set(JPEG_V2)), "A publishes v2")
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's open after the window")
        assertArrayEquals(JPEG_V2, bAvatars.stored[A], "B's avatar after A changed it")
        assertEquals(now, bStore.contact(A)?.fetchedAt, "B's fetchedAt advanced")
        assertEquals(now, bStore.contact(A)?.avatarAt, "B's avatarAt advanced (the decoded cache's version)")
    }

    @Test
    fun `a due refetch of an unchanged picture neither downloads nor rewrites it`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        val gets = server.blobGets.size
        val puts = bAvatars.puts
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's refetch")
        assertEquals(gets, server.blobGets.size, "B's object-store GETs for an unchanged picture: ${server.blobGets}")
        assertEquals(puts, bAvatars.puts, "B's avatar writes for an unchanged picture")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar")
        assertEquals(A, bStore.contact(A)?.avatarFile, "B's avatar file reference")
        assertEquals(now, bStore.contact(A)?.fetchedAt, "B's fetchedAt still advances (the refresh window)")
        assertEquals(T0, bStore.contact(A)?.avatarAt, "B's avatarAt (the decoded cache's version) for the same picture")
    }

    @Test
    fun `a due refetch downloads the same picture again when B's cached file is gone`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        bAvatars.stored.remove(A)
        val gets = server.blobGets.size
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's refetch")
        assertEquals(gets + 1, server.blobGets.size, "B's object-store GETs for a lost file: ${server.blobGets}")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar after the re-download")
        assertEquals(now, bStore.contact(A)?.avatarAt, "B's avatarAt after the re-download")
    }

    @Test
    fun `an open inside the refresh window does not refetch, so B keeps v1 until the window ends`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        publishA(AvatarChange.Set(JPEG_V2))
        val gets = server.calls.count { it.callerAci == B }
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS - 1

        assertNull(bOpensConversation(), "B fetched inside the window")
        assertEquals(gets, server.calls.count { it.callerAci == B }, "B's requests inside the window")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar inside the window")
    }

    @Test
    fun `a picture published after B already held the key reaches B on the next open`() {
        assertTrue(bStore.setContactProfileKey(A, aStore.selfProfileKey()), "B stored A's key")
        assertEquals(ProfileSyncResult.NotFound, bSync.fetchContact(A), "B's key-share fetch before A published")
        assertEquals(PublishResult.Published, publishA(AvatarChange.Set(JPEG_V1)), "A publishes later")

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's next open (never fetched, so due)")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar")
    }

    @Test
    fun `A removing the picture removes it from B on the next due fetch`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        publishA(AvatarChange.Remove)
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's refetch")
        assertNull(bAvatars.stored[A], "B still caches the removed avatar")
        assertNull(bStore.contact(A)?.avatarFile, "B's avatar file reference")
    }

    @Test
    fun `an avatar download that fails keeps B's previous picture and logs avatar_fetch_failed`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        publishA(AvatarChange.Set(JPEG_V2))
        // The object store lost v2: the presigned GET answers 404.
        server.objects.remove(checkNotNull(aStore.selfProfile()?.avatarKey))
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's refetch (the name still opens)")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar after a failed download")
        assertEquals(A, bStore.contact(A)?.avatarFile, "B's avatar file reference after a failed download")
        assertTrue("avatar_fetch_failed" in bLog.events, "events ${bLog.events}")
        assertFalse("avatar_undecryptable" in bLog.events, "events ${bLog.events}")
    }

    @Test
    fun `an avatar that does not decrypt keeps B's previous picture and logs avatar_undecryptable`() {
        publishA(AvatarChange.Set(JPEG_V1))
        shareKeyWithB()
        publishA(AvatarChange.Set(JPEG_V2))
        val objectKey = checkNotNull(aStore.selfProfile()?.avatarKey)
        val tampered = checkNotNull(server.objects[objectKey]).copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
        server.objects[objectKey] = tampered
        now = T0 + ProfileRefresh.REFRESH_AFTER_MS

        assertEquals(ProfileSyncResult.Updated, bOpensConversation(), "B's refetch (the name still opens)")
        assertArrayEquals(JPEG_V1, bAvatars.stored[A], "B's avatar after an undecryptable download")
        assertTrue("avatar_undecryptable" in bLog.events, "events ${bLog.events}")
        assertFalse("avatar_fetch_failed" in bLog.events, "events ${bLog.events}")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        val JPEG_V1 = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 1, 1, 1, 0xff.toByte(), 0xd9.toByte())
        val JPEG_V2 = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 2, 2, 2, 2, 0xff.toByte(), 0xd9.toByte())
    }
}
