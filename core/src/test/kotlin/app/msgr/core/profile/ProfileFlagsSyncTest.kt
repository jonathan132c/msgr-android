package app.msgr.core.profile

import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Base64

/**
 * MSGR-33.6-ANDROID: a peer's flag is opened and stored wherever a peer profile is fetched and stored
 * ([ProfileSync.fetchContact]). Only a flag that opens under the contact's key to `screenshotsAllowed: true` stores
 * true; absent, false, tampered, another key's and an undecryptable profile store false, and a failed download
 * changes nothing.
 */
class ProfileFlagsSyncTest {
    private val server = FakeProfileServer()
    private val aStore = InMemoryProfileStore()
    private val bStore = InMemoryProfileStore()

    private object NoAvatars : AvatarCache {
        override fun put(
            aci: String,
            jpeg: ByteArray,
        ): String = "avatars/$aci"

        override fun delete(aci: String) = Unit

        override fun contains(aci: String): Boolean = false
    }

    /** A's primary device publishes its profile with [flag] (null = a linked device: the key is omitted). */
    private fun publishA(flag: Boolean?) {
        val result =
            ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), aStore, A, { flag })
                .publish("Ada Lovelace", "Analytical engines")
        assertEquals(PublishResult.Published, result, "A's publish")
    }

    private fun bSync(transport: HttpTransport = server.transport(B)): ProfileSync {
        val client = DefaultProfileClient(transport, B)
        return ProfileSync(client, bStore, server.blobs(), NoAvatars, { T0 })
    }

    private fun bHoldsAKey() {
        bStore.setContactProfileKey(A, aStore.selfProfileKey())
    }

    private fun stored(): Boolean? = bStore.contact(A)?.screenshotsAllowed

    @Test
    fun `a flag that opens to true is stored with the profile`() {
        publishA(true)
        bHoldsAKey()

        assertEquals(ProfileSyncResult.Updated, bSync().fetchContact(A), "fetch")

        assertEquals(true, stored(), "stored flag")
    }

    @Test
    fun `false, an absent flag and a linked device's publish store false`() {
        bHoldsAKey()
        publishA(false)
        bSync().fetchContact(A)
        assertEquals(false, stored(), "flag false")

        server.flags.clear()
        publishA(null)
        bSync().fetchContact(A)
        assertEquals(false, stored(), "no flag stored on the relay")
    }

    @Test
    fun `a tampered flag and another key's flag store false`() {
        publishA(true)
        bHoldsAKey()
        val good = Base64.getDecoder().decode(checkNotNull(server.flags[A]))

        val flipped = good.copyOf().also { it[30] = (it[30].toInt() xor 1).toByte() }
        server.flags[A] = Base64.getEncoder().encodeToString(flipped)
        bSync().fetchContact(A)
        assertEquals(false, stored(), "tampered flag")

        server.flags[A] = Base64.getEncoder().encodeToString(ProfileFlags.seal(ProfileKey.generate(), true))
        bSync().fetchContact(A)
        assertEquals(false, stored(), "a flag sealed under another key")

        server.flags[A] = "!!not base64!!"
        assertEquals(ProfileSyncResult.Updated, bSync().fetchContact(A), "a bad flag does not fail the profile")
        assertEquals(false, stored(), "an undecodable flag")
        assertEquals("Ada Lovelace", bStore.contact(A)?.name, "the name still opened beside a bad flag")
    }

    @Test
    fun `a held true flag falls back to false when the profile is gone or no longer opens`() {
        publishA(true)
        bHoldsAKey()
        bSync().fetchContact(A)
        assertEquals(true, stored(), "precondition: flag stored")

        bStore.setContactProfileKey(A, ProfileKey.generate())
        assertEquals(ProfileSyncResult.Undecryptable, bSync().fetchContact(A), "fetch under a wrong key")
        assertEquals(false, stored(), "after the name stopped opening")

        bHoldsAKey()
        bSync().fetchContact(A)
        assertEquals(true, stored(), "re-stored")
        server.profiles.remove(A)
        assertEquals(ProfileSyncResult.NotFound, bSync().fetchContact(A), "fetch of a removed profile")
        assertEquals(false, stored(), "after a 404")
    }

    @Test
    fun `a failed download keeps the held flag, a decrypt failure does not`() {
        publishA(true)
        bHoldsAKey()
        bSync().fetchContact(A)
        val offline =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = throw IOException("offline")
            }
        val serverError =
            object : HttpTransport {
                override fun execute(request: HttpRequest): HttpResponse = HttpResponse(503, "{}")
            }

        val unreachable = ProfileSyncResult.Failed(ProfileFailure.NetworkUnavailable)
        assertEquals(unreachable, bSync(offline).fetchContact(A), "offline")
        assertEquals(true, stored(), "flag after an offline fetch")
        assertEquals(ProfileSyncResult.Failed(ProfileFailure.Rejected(503)), bSync(serverError).fetchContact(A), "503")
        assertEquals(true, stored(), "flag after a 503")
    }

    @Test
    fun `a contact that was never stored gets no row from a flag clear`() {
        assertEquals(ProfileSyncResult.NotFound, bSync().fetchContact(A), "fetch of nobody")

        assertEquals(null, bStore.contact(A), "a 404 created a contact row")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
