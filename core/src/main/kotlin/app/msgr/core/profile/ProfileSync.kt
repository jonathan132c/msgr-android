package app.msgr.core.profile

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.log.Logger
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Where decrypted avatars are kept: :app writes an EncryptedFile under filesDir/avatars/<aci>, so no avatar plaintext
 * touches disk. Blocking.
 */
interface AvatarCache {
    /** Stores [jpeg] as [aci]'s avatar (replacing any earlier one) and returns the file reference to record. */
    @Throws(IOException::class)
    fun put(
        aci: String,
        jpeg: ByteArray,
    ): String

    /** Deletes [aci]'s cached avatar; a no-op when there is none. */
    fun delete(aci: String)

    /** Whether [aci]'s avatar is still cached, so a refetch of the same picture may skip the download. */
    fun contains(aci: String): Boolean
}

/** What [ProfileSync.fetchContact] did; carries no profile data. */
sealed interface ProfileSyncResult {
    /** The stored key opened the profile: name and about (and the avatar, when set) are stored. */
    data object Updated : ProfileSyncResult

    /**
     * No key is stored for the contact, or it does not open what the server holds: nothing is stored, so the title
     * stays the username / address-book name / number fallback ([ContactTitle]).
     */
    data object Undecryptable : ProfileSyncResult

    /** The account has no profile (404); nothing changes. */
    data object NotFound : ProfileSyncResult

    /** The fetch failed; nothing changes and a later trigger retries. */
    data class Failed(
        val failure: ProfileFailure,
    ) : ProfileSyncResult
}

/**
 * Fetches and decrypts a contact's profile (MSGR-2.8-ANDROID): GET /profile/{aci}, then the name and about are opened
 * with the profile key that contact shared ([ProfileStore.setContactProfileKey]). Only a profile the stored key opens
 * is ever stored, so a device without the key — or with a stale or wrong one — keeps the username / number fallback.
 * The avatar is fetched from its presigned https URL through [blobs] (capped at the server's 1 MiB), decrypted and
 * handed to [avatars]; an avatar that fails to arrive or open leaves the name stored and the old avatar in place.
 *
 * Blocking; run it off the main thread and outside the protocol lock. Logs event names only.
 */
class ProfileSync(
    private val client: ProfileClient,
    private val store: ProfileStore,
    private val blobs: BlobTransport,
    private val avatars: AvatarCache,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** Fetches [aci]'s profile and stores what the stored key opens. */
    // detekt ReturnCount: a guard-clause sequence; each early return is one typed result.
    @Suppress("ReturnCount")
    fun fetchContact(aci: String): ProfileSyncResult {
        val fetched =
            when (val result = client.get(aci)) {
                is ProfileResult.Success -> result.value ?: return ProfileSyncResult.NotFound
                is ProfileFailure -> {
                    logger?.warn(TAG, "profile_fetch_failed")
                    return ProfileSyncResult.Failed(result)
                }
            }
        val contact = store.contact(aci)
        val key = contact?.profileKey ?: return ProfileSyncResult.Undecryptable
        storeScreenshotFlag(aci, key, fetched.flagsCiphertext)
        val name =
            (ProfileCipher.decryptText(key, aci, ProfileField.Name, fetched.nameCiphertext) as? ProfileDecrypt.Text)
                ?.value
        if (name == null) {
            logger?.warn(TAG, "profile_undecryptable")
            return ProfileSyncResult.Undecryptable
        }
        val about =
            (ProfileCipher.decryptText(key, aci, ProfileField.About, fetched.aboutCiphertext) as? ProfileDecrypt.Text)
                ?.value
        val now = clock()
        val held = contact.storedAvatar
        val avatar =
            when (val url = fetched.avatarUrl) {
                null -> {
                    avatars.delete(aci)
                    null
                }
                else -> {
                    val id = avatarId(url)
                    // MSGR-2.14-ANDROID review: the same picture as the cached one is neither downloaded nor rewritten,
                    // and keeps its replacement time — the decoded-avatar cache's version — so it is not decoded anew.
                    // A cached file that has gone is downloaded again.
                    if (held != null && held.id == id && avatars.contains(aci)) {
                        held
                    } else {
                        fetchAvatar(aci, key, url)?.let { StoredAvatar(it, id, now) } ?: held
                    }
                }
            }
        store.setContactProfile(aci, name, about, avatar, now)
        return ProfileSyncResult.Updated
    }

    /**
     * MSGR-33.6-ANDROID: what the profile's flags field opens to is stored — true, false, or null (absent or
     * unreadable, which CLEARS an earlier true so a stale dot never outlives it). It runs before the name is opened,
     * so a wrong or rotated key clears it too, and after a successful GET only: a failed or 404 fetch never reaches
     * it, so a download failure leaves the stored flag alone while a decrypt failure clears it.
     */
    private fun storeScreenshotFlag(
        aci: String,
        key: ProfileKey,
        flagsCiphertext: ByteArray?,
    ) {
        val flag = flagsCiphertext?.let { ProfileFlags.open(key, it) }
        if (flagsCiphertext != null && flag == null) logger?.warn(TAG, "profile_flags_undecryptable")
        store.setContactScreenshotsAllowed(aci, flag)
    }

    // detekt ReturnCount: each failed step (no response, a refused GET, no tag match) is its own early null.
    @Suppress("ReturnCount")
    private fun fetchAvatar(
        aci: String,
        key: ProfileKey,
        url: String,
    ): String? {
        val sink = CappedSink(ProfileCipher.AVATAR_MAX_CIPHERTEXT_BYTES)
        val status =
            try {
                blobs.get(url, sink)
            } catch (_: IOException) {
                logger?.warn(TAG, "avatar_fetch_failed")
                return null
            }
        if (status !in HTTP_OK) {
            logger?.warn(TAG, "avatar_fetch_failed")
            return null
        }
        val opened = ProfileCipher.decryptAvatar(key, aci, sink.toByteArray()) as? ProfileDecrypt.Bytes
        if (opened == null) {
            logger?.warn(TAG, "avatar_undecryptable")
            return null
        }
        return try {
            avatars.put(aci, opened.bytes)
        } catch (_: IOException) {
            logger?.warn(TAG, "avatar_store_failed")
            null
        }
    }

    /** Refuses to buffer more than [max] bytes: the avatar URL is the server's, its size is not trusted. */
    private class CappedSink(
        private val max: Int,
    ) : ByteArrayOutputStream() {
        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            if (size() + len > max) throw IOException("avatar over the size limit")
            super.write(b, off, len)
        }

        override fun write(b: Int) {
            if (size() + 1 > max) throw IOException("avatar over the size limit")
            super.write(b)
        }
    }

    /** The avatar identity rule. */
    companion object {
        private const val TAG = "msgr.profile"
        private val HTTP_OK = 200..299

        /**
         * Which picture [url] serves: the URL without its query and fragment. GET /profile/{aci} signs the avatar's
         * GET anew each time, but the object path is the avatarKey the owner claimed, minted fresh on every upload
         * (`avatars/<aci>/<22 base64url>`), so the path changes exactly when the picture does.
         */
        fun avatarId(url: String): String = url.substringBefore('#').substringBefore('?')
    }
}
