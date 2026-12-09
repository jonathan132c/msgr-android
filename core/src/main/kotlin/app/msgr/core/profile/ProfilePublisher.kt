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
    /** The server stored the new profile, and (for [ProfilePublisher.publish]) so did [ProfileStore.setSelfProfile]. */
    data object Published : PublishResult

    /** [field] is over its bucket (or contains U+0000); refused before any request. */
    data class TooLong(
        val field: ProfileField,
    ) : PublishResult

    /** The avatar would encrypt to more than the server's 1 MiB; refused before any request. */
    data object AvatarTooLarge : PublishResult

    /** A request failed; nothing local changed. */
    data class Failed(
        val failure: ProfileFailure,
    ) : PublishResult
}

/**
 * Publishes this account's profile (MSGR-2.8-ANDROID): the name and about are encrypted under the profile key
 * ([ProfileCipher]); a new avatar is encrypted, then POST /profile/avatar/upload-url {contentLength = ciphertext
 * length}, then PUT to the presigned URL through [blobs] (no msgr credential); then PUT /profile with exactly
 * nameCiphertext, aboutCiphertext and the optional avatarKey (plus flagsCiphertext from [publishFlags] alone, the
 * primary device's screenshot flag, MSGR-33.6-ANDROID). The body has no number field at all, which is how "Who can see
 * my number" holds for profiles: the number is never placed in one.
 *
 * Blocking; run it off the main thread. Logs event names only, never a name or about text.
 */
class ProfilePublisher(
    private val client: ProfileClient,
    private val blobs: BlobTransport,
    private val store: ProfileStore,
    private val selfAci: String,
    private val avatars: AvatarCache? = null,
    private val logger: Logger? = null,
) {
    // MSGR-33.6-ANDROID: publish() and publishFlags() both read the stored SelfProfile and then PUT it whole, so they
    // run one at a time: a launch flags PUT can never resend a stale name over a ProfileRoute save in flight.
    private val putLock = Any()

    /**
     * Encrypts and publishes [name], [about] and the [avatar] change; see [PublishResult]. The body never carries
     * flagsCiphertext, so the relay keeps the stored screenshot flag and a name edit works against a relay that
     * predates MSGR-33.2-SERVER.
     */
    fun publish(
        name: String,
        about: String,
        avatar: AvatarChange = AvatarChange.Keep,
    ): PublishResult = synchronized(putLock) { publishLocked(name, about, avatar) }

    /**
     * MSGR-33.6-ANDROID: seals [screenshotsAllowed] ([ProfileFlags]) and PUTs it with this account's LAST PUBLISHED
     * profile — name, about and avatarKey as [ProfileStore.selfProfile] holds them — because PUT /profile requires the
     * two text fields. It never calls [ProfileStore.setSelfProfile]: nothing about the profile itself changed. With no
     * published profile yet the name and about go as the empty string ([ContactTitle] treats a blank name as none, so
     * peers' titles do not change) and no avatarKey, which is what lets the warning dot reach an account that never
     * set a name. Only the primary device calls it ([ScreenshotFlagSync]).
     */
    fun publishFlags(screenshotsAllowed: Boolean): PublishResult = synchronized(putLock) {
        val key = store.selfProfileKey()
        val previous = store.selfProfile()
        val name = previous?.name.orEmpty()
        val about = previous?.about.orEmpty()
        val upload =
            ProfileUpload(
                nameCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.Name, name),
                aboutCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.About, about),
                avatarKey = previous?.avatarKey,
                flagsCiphertext = ProfileFlags.seal(key, screenshotsAllowed),
            )
        val put = client.put(upload)
        if (put is ProfileFailure) {
            logger?.warn(TAG, "profile_flags_publish_failed")
            PublishResult.Failed(put)
        } else {
            logger?.info(TAG, "profile_flags_published")
            PublishResult.Published
        }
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
        val upload =
            ProfileUpload(
                nameCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.Name, name),
                aboutCiphertext = ProfileCipher.encryptText(key, selfAci, ProfileField.About, about),
                avatarKey = avatarKey,
            )
        val put = client.put(upload)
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
