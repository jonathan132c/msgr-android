package app.msgr.core.profile

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.log.Logger
import java.io.ByteArrayInputStream
import java.io.IOException

/** What to do with the avatar when publishing. */
sealed interface AvatarChange {
    /** Keep whatever avatar PUT /profile last claimed (none stays none). */
    data object Keep : AvatarChange

    /** Remove the avatar. */
    data object Remove : AvatarChange

    /** Replace it with [jpeg] (already sanitized and small enough: see [ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES]). */
    class Set(
        val jpeg: ByteArray,
    ) : AvatarChange {
        override fun toString(): String = "Set(${jpeg.size})"
    }
}

/** Outcome of [ProfilePublisher.publish]; carries no profile data. */
sealed interface PublishResult {
    /** The server stored the new profile, and so did [ProfileStore.setSelfProfile]. */
    data object Published : PublishResult

    /** [field] is over its bucket (or contains U+0000); refused before any request. */
    data class TooLong(
        val field: ProfileField,
    ) : PublishResult

    /** The avatar would encrypt to more than the server's 1 MiB; refused before any request. */
    data object AvatarTooLarge : PublishResult

    /** [ProfilePublisher.publishFlags] with no published profile yet: nothing to re-PUT, so no request (MSGR-33.6). */
    data object NoProfile : PublishResult

    /** [ProfilePublisher.publishFlags] on a device that never writes the flag (linked, or the setting unreadable). */
    data object NotPrimary : PublishResult

    /** A request failed; nothing local changed. */
    data class Failed(
        val failure: ProfileFailure,
    ) : PublishResult
}

/**
 * Publishes this account's profile (MSGR-2.8-ANDROID): the name and about are encrypted under the profile key
 * ([ProfileCipher]); a new avatar is encrypted, then POST /profile/avatar/upload-url {contentLength = ciphertext
 * length}, then PUT to the presigned URL through [blobs] (no msgr credential); then PUT /profile with exactly
 * nameCiphertext, aboutCiphertext and the optional avatarKey. The body has no number field at all, which is how "Who
 * can see my number" holds for profiles: the number is never placed in one.
 *
 * Blocking; run it off the main thread. Logs event names only, never a name or about text.
 */
// detekt LongParameterList: the collaborators of one publish pipeline (client, blobs, store, id, flag, cache, logger).
@Suppress("LongParameterList")
class ProfilePublisher(
    private val client: ProfileClient,
    private val blobs: BlobTransport,
    private val store: ProfileStore,
    private val selfAci: String,
    /**
     * The screenshot flag this device may publish (MSGR-33.6-ANDROID): true = screenshots allowed, false = blocked,
     * null = not this device's to write (a linked device, or an unreadable setting), which OMITS the key from the PUT.
     * Read fresh inside every publish, never cached.
     */
    private val flags: () -> Boolean?,
    private val avatars: AvatarCache? = null,
    private val logger: Logger? = null,
) {
    /** Serializes [publish] and [publishFlags]: a flags re-PUT must read the name AFTER an edit in flight stored it. */
    private val lock = Any()

    /** Encrypts and publishes [name], [about] and the [avatar] change; see [PublishResult]. */
    fun publish(
        name: String,
        about: String,
        avatar: AvatarChange = AvatarChange.Keep,
    ): PublishResult = synchronized(lock) { publishLocked(name, about, avatar) }

    /**
     * Re-PUTs the stored profile with this device's current flag (MSGR-33.6-ANDROID): PUT /profile requires the name
     * and about, so they are sealed again from [ProfileStore.selfProfile] with fresh nonces and the previous
     * avatarKey. [PublishResult.NoProfile] before a profile was ever saved and [PublishResult.NotPrimary] when [flags]
     * is null; both send nothing. Event names only; the flag's value is never logged.
     */
    // detekt ReturnCount: a guard-clause sequence; each early return is one typed result.
    @Suppress("ReturnCount")
    fun publishFlags(): PublishResult = synchronized(lock) {
        val flag = flags() ?: return PublishResult.NotPrimary
        val current = store.selfProfile()
        if (current == null) {
            logger?.info(TAG, "profile_flags_skipped_no_profile")
            return PublishResult.NoProfile
        }
        if (!ProfileCipher.fits(ProfileField.Name, current.name)) return PublishResult.TooLong(ProfileField.Name)
        if (!ProfileCipher.fits(ProfileField.About, current.about)) return PublishResult.TooLong(ProfileField.About)
        val put = client.put(upload(store.selfProfileKey(), current.name, current.about, current.avatarKey, flag))
        if (put is ProfileFailure) {
            logger?.warn(TAG, "profile_flags_publish_failed")
            return PublishResult.Failed(put)
        }
        logger?.info(TAG, "profile_flags_published")
        PublishResult.Published
    }

    // detekt ReturnCount: a guard-clause sequence; each early return is one typed result.
    @Suppress("ReturnCount")
    private fun publishLocked(
        name: String,
        about: String,
        avatar: AvatarChange,
    ): PublishResult {
        if (!ProfileCipher.fits(ProfileField.Name, name)) return PublishResult.TooLong(ProfileField.Name)
        if (!ProfileCipher.fits(ProfileField.About, about)) return PublishResult.TooLong(ProfileField.About)
        if (avatar is AvatarChange.Set && avatar.jpeg.size > ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES) {
            return PublishResult.AvatarTooLarge
        }
        val key = store.selfProfileKey()
        val previous = store.selfProfile()
        val avatarKey =
            when (val resolved = avatarKey(key, previous, avatar)) {
                is Uploaded.Key -> resolved.avatarKey
                is Uploaded.Failed -> return PublishResult.Failed(resolved.failure)
            }
        val put = client.put(upload(key, name, about, avatarKey, flags()))
        if (put is ProfileFailure) {
            logger?.warn(TAG, "profile_publish_failed")
            return PublishResult.Failed(put)
        }
        val avatarFile =
            when (avatar) {
                AvatarChange.Keep -> previous?.avatarFile
                AvatarChange.Remove -> null.also { avatars?.delete(selfAci) }
                is AvatarChange.Set -> cacheOwn(avatar.jpeg)
            }
        store.setSelfProfile(SelfProfile(name, about, avatarKey, avatarFile))
        logger?.info(TAG, "profile_published")
        return PublishResult.Published
    }

    /** The PUT body: both texts sealed anew and, on a primary device, the sealed flag; no number field exists. */
    private fun upload(
        key: ProfileKey,
        name: String,
        about: String,
        avatarKey: String?,
        flag: Boolean?,
    ) = ProfileUpload(
        nameCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.Name, name),
        aboutCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.About, about),
        avatarKey = avatarKey,
        flagsCiphertext = flag?.let { ProfileFlags.seal(key, it) },
    )

    /** The avatarKey the PUT claims: the previous one, none, or a freshly uploaded one. */
    private fun avatarKey(
        key: ProfileKey,
        previous: SelfProfile?,
        avatar: AvatarChange,
    ): Uploaded = when (avatar) {
        AvatarChange.Keep -> Uploaded.Key(previous?.avatarKey)
        AvatarChange.Remove -> Uploaded.Key(null)
        is AvatarChange.Set -> uploadAvatar(key, avatar.jpeg)
    }

    // detekt ReturnCount: no slot, and no response to the PUT, are each an early typed failure.
    @Suppress("ReturnCount")
    private fun uploadAvatar(
        key: ProfileKey,
        jpeg: ByteArray,
    ): Uploaded {
        val ciphertext = ProfileCipher.encryptAvatar(key, selfAci, jpeg)
        val slot =
            when (val result = client.avatarUploadUrl(ciphertext.size.toLong())) {
                is ProfileResult.Success -> result.value
                is ProfileFailure -> return Uploaded.Failed(result)
            }
        val status =
            try {
                blobs.put(slot.uploadUrl, slot.uploadHeaders, ciphertext.size.toLong()) {
                    ByteArrayInputStream(ciphertext)
                }
            } catch (_: IOException) {
                return Uploaded.Failed(ProfileFailure.NetworkUnavailable)
            }
        return if (status in HTTP_OK) Uploaded.Key(slot.avatarKey) else Uploaded.Failed(ProfileFailure.Rejected(status))
    }

    private fun cacheOwn(jpeg: ByteArray): String? = try {
        avatars?.put(selfAci, jpeg)
    } catch (_: IOException) {
        logger?.warn(TAG, "avatar_store_failed")
        null
    }

    private sealed interface Uploaded {
        class Key(
            val avatarKey: String?,
        ) : Uploaded

        class Failed(
            val failure: ProfileFailure,
        ) : Uploaded
    }

    private companion object {
        const val TAG = "msgr.profile"
        val HTTP_OK = 200..299
    }
}
