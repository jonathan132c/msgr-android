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

    /** [ProfilePublisher.publishFlags] found the relay already holding this device's flag: no PUT (MSGR-33.6). */
    data object Unchanged : PublishResult

    /**
     * [ProfilePublisher.publishFlags] found a relay profile this device cannot re-seal (its name or about does not open
     * under the stored key, or its avatar URL names no avatarKey of this account): no PUT, so nothing set elsewhere is
     * overwritten (MSGR-33.6).
     */
    data object Unreadable : PublishResult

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

    /** An avatarKey of this account (`avatars/<self aci>/<22 base64url>`), the tail of its avatar URL's path. */
    private val ownAvatarKey = Regex("avatars/${Regex.escape(selfAci.lowercase())}/[A-Za-z0-9_-]{22}$")

    /** Encrypts and publishes [name], [about] and the [avatar] change; see [PublishResult]. */
    fun publish(
        name: String,
        about: String,
        avatar: AvatarChange = AvatarChange.Keep,
    ): PublishResult = synchronized(lock) { publishLocked(name, about, avatar) }

    /**
     * Re-PUTs this account's profile with this device's current flag (MSGR-33.6-ANDROID). PUT /profile requires the
     * name and about, so they are taken from what the relay holds NOW (GET /profile/{self}), opened under the stored
     * key and sealed again with fresh nonces beside the relay's avatarKey: a name, about or picture another device
     * published is never put back to this device's older copy. Only when the relay has no profile yet (404) are the
     * texts this device's [ProfileStore.selfProfile]. Sends nothing when: [flags] is null ([PublishResult.NotPrimary]),
     * this device never saved a profile ([PublishResult.NoProfile]), the GET fails ([PublishResult.Failed]), the relay
     * already holds this flag ([PublishResult.Unchanged]), or the relay's profile cannot be re-sealed
     * ([PublishResult.Unreadable]). Event names only; the flag's value is never logged.
     */
    // detekt ReturnCount: a guard-clause sequence; each early return is one typed result.
    @Suppress("ReturnCount")
    fun publishFlags(): PublishResult = synchronized(lock) {
        val flag = flags() ?: return PublishResult.NotPrimary
        val local = store.selfProfile()
        if (local == null) {
            logger?.info(TAG, "profile_flags_skipped_no_profile")
            return PublishResult.NoProfile
        }
        val key = store.selfProfileKey()
        val relay =
            when (val fetched = client.get(selfAci)) {
                is ProfileResult.Success -> fetched.value
                is ProfileFailure -> {
                    logger?.warn(TAG, "profile_flags_publish_failed")
                    return PublishResult.Failed(fetched)
                }
            }
        val current =
            if (relay == null) {
                local
            } else {
                if (relay.flagsCiphertext?.let { ProfileFlags.open(key, it) } == flag) {
                    logger?.info(TAG, "profile_flags_unchanged")
                    return PublishResult.Unchanged
                }
                relayProfile(key, relay) ?: return PublishResult.Unreadable.also {
                    logger?.warn(TAG, "profile_flags_relay_unreadable")
                }
            }
        if (!ProfileCipher.fits(ProfileField.Name, current.name)) return PublishResult.TooLong(ProfileField.Name)
        if (!ProfileCipher.fits(ProfileField.About, current.about)) return PublishResult.TooLong(ProfileField.About)
        val put = client.put(upload(key, current.name, current.about, current.avatarKey, flag))
        if (put is ProfileFailure) {
            logger?.warn(TAG, "profile_flags_publish_failed")
            return PublishResult.Failed(put)
        }
        logger?.info(TAG, "profile_flags_published")
        PublishResult.Published
    }

    /**
     * The relay's copy of this account's profile as texts to re-seal: name and about opened under [key], and the
     * avatarKey its avatar URL serves (the URL's path ends with the object key the owner claimed, see
     * [ProfileSync.avatarId]). Null when either text does not open or a URL names no avatarKey of this account.
     */
    private fun relayProfile(
        key: ProfileKey,
        relay: FetchedProfile,
    ): SelfProfile? {
        val name =
            (ProfileCipher.decryptText(key, selfAci, ProfileField.Name, relay.nameCiphertext) as? ProfileDecrypt.Text)
        val about =
            (ProfileCipher.decryptText(key, selfAci, ProfileField.About, relay.aboutCiphertext) as? ProfileDecrypt.Text)
        val avatarKey = relay.avatarUrl?.let { ownAvatarKey.find(ProfileSync.avatarId(it))?.value }
        val avatarReadable = relay.avatarUrl == null || avatarKey != null
        return if (name != null && about != null && avatarReadable) {
            SelfProfile(name.value, about.value, avatarKey)
        } else {
            null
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
