package app.msgr.android.profile

import app.msgr.android.log.MsgrLogger
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.ProfileClient
import app.msgr.core.profile.ProfileFetchRetry
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfilePublisher
import app.msgr.core.profile.ProfileRefresh
import app.msgr.core.profile.ProfileStore
import app.msgr.core.profile.ProfileSync
import app.msgr.core.profile.ProfileSyncResult
import app.msgr.core.profile.PublishResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Profiles on this device (MSGR-2.8-ANDROID), built by Messaging with the rest of the runtime: publishing this
 * account's profile and fetching a contact's once they shared their key. [store] is msgr.db's ProfileDao behind the
 * dbHopping proxy, so every store call runs on the single-writer dispatcher; the HTTP and the avatar GET/PUT run on
 * [scope]'s IO threads and never under the protocol lock.
 */
// detekt LongParameterList: each is a seam Messaging wires (store, HTTP, blobs, cache, account, scope, clock).
@Suppress("LongParameterList")
class ProfileRuntime internal constructor(
    /** ProfileDao behind the single-writer hop; the Outbox's key share reads it. */
    internal val store: ProfileStore,
    client: ProfileClient,
    blobs: BlobTransport,
    /** The decrypted-avatar cache (EncryptedFile per account). */
    val avatars: EncryptedAvatarStore,
    private val selfAci: String,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /**
     * The screenshot flag this device may publish (MSGR-33.6-ANDROID): true allowed, false blocked, null when it is not
     * this device's to write (a linked device) or the setting is not read yet — which omits the key.
     */
    flags: () -> Boolean?,
) {
    private val sync = ProfileSync(client, store, blobs, avatars, clock, MsgrLogger)
    private val publisher = ProfilePublisher(client, blobs, store, selfAci, flags, avatars, MsgrLogger)

    /**
     * A peer shared [key] in a received message (MessageReceiver's onProfileKey, under the protocol lock): stored now,
     * and when it is new the profile is fetched in the background, off the lock. Never throws.
     */
    fun onProfileKey(
        sourceAci: String,
        key: ProfileKey,
    ) {
        val changed =
            try {
                store.setContactProfileKey(sourceAci, key)
            } catch (e: CancellationException) {
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: a failed key write must never fail the message that carried it.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                MsgrLogger.error(TAG, "profile_key_store_failed", e)
                false
            }
        if (changed) fetch(sourceAci)
    }

    private val fetches = FetchCoalescer()

    /**
     * Fetches and decrypts [aci]'s profile in the background. The peer shares its key once, so a transient failure
     * (offline, 429, 5xx) is retried here on [ProfileFetchRetry]'s backoff rather than waiting for a key share that
     * will not come; after the last retry the title keeps the username / number fallback until the next changed key.
     * At most one fetch per contact runs at a time ([FetchCoalescer], MSGR-11.24-ANDROID): a call while one is running
     * makes it run once more when it ends, so a burst of key changes is two fetches, not one retry chain each.
     */
    fun fetch(aci: String) {
        if (!fetches.request(aci)) return
        scope.launch {
            var again = true
            try {
                while (again) {
                    fetchWithRetries(aci)
                    again = fetches.finish(aci)
                }
            } finally {
                // Cancelled mid-fetch (the runtime's scope ended): free the slot; finish() already freed it otherwise.
                if (again) fetches.abandon(aci)
            }
        }
    }

    /**
     * The conversation with [aci] opened (MSGR-2.14-ANDROID): when [ProfileRefresh] says their profile is due — never
     * opened, or fetched an hour or more ago — it is fetched again through [fetch], so a picture they set or changed
     * since shows. Returns whether a fetch was requested. Blocking store read: call it off the main thread. Never
     * throws.
     */
    fun refreshIfStale(aci: String): Boolean {
        val due =
            try {
                ProfileRefresh.isDue(store.contact(aci), clock())
            } catch (e: CancellationException) {
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: SQLCipher or Keystore; a failed read only skips this refresh.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                MsgrLogger.error(TAG, "profile_refresh_read_failed", e)
                false
            }
        if (due) fetch(aci)
        return due
    }

    private suspend fun fetchWithRetries(aci: String) {
        var attempt = 1
        // A thrown failure (SQLCipher, Keystore, I/O) is logged in fetchOnce and not retried (null wait).
        var wait = fetchOnce(aci)?.let { ProfileFetchRetry.delayAfter(attempt, it) }
        while (wait != null) {
            delay(wait)
            attempt++
            wait = fetchOnce(aci)?.let { ProfileFetchRetry.delayAfter(attempt, it) }
        }
    }

    private fun fetchOnce(aci: String): ProfileSyncResult? = try {
        sync.fetchContact(aci)
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: SQLCipher, Keystore or I/O; logged, never thrown at the process.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(TAG, "profile_fetch_failed", e)
        null
    }

    /** Encrypts and publishes this account's profile. Blocking: call it on IO. */
    fun publish(
        name: String,
        about: String,
        avatar: AvatarChange,
    ): PublishResult = publisher.publish(name, about, avatar)

    /**
     * Re-PUTs the stored profile with this device's current screenshot flag on [scope]'s IO threads
     * (MSGR-33.6-ANDROID), for the launch and for every change of Block screenshots; nothing goes out before a
     * profile was saved or on a linked device. The outcome is logged by event name only (never the flag); never throws.
     */
    fun publishFlags() {
        scope.launch {
            try {
                publisher.publishFlags()
            } catch (e: CancellationException) {
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: SQLCipher, Keystore or I/O; logged, never thrown at the process.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                MsgrLogger.error(TAG, "profile_flags_publish_failed", e)
            }
        }
    }

    /** This account's id, whose avatar [avatars] caches under its own name. */
    val ownAci: String get() = selfAci

    private companion object {
        const val TAG = "msgr.profile"
    }
}
