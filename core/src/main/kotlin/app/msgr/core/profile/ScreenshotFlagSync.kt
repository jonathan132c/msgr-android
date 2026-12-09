package app.msgr.core.profile

import app.msgr.core.devices.LinkedDevice
import app.msgr.core.log.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * Publishes the screenshot flag (MSGR-33.6-ANDROID): the PRIMARY device (deviceId 1) follows its own Block screenshots
 * setting and PUTs the sealed flag through [ProfilePublisher.publishFlags] — once at launch, with the stored value, and
 * again on every change. A linked device never writes it: [follow] returns at once there, so the flag always names the
 * one phone whose setting it is.
 *
 * The flow's first value is the launch publish; later values are the changes. [conflate] keeps a toggle burst to the
 * latest value, and a failed PUT (offline, a relay older than MSGR-33.2-SERVER answering 400) is logged by the
 * publisher and retried by the next change or the next launch — it never ends the follower. The PUT is blocking and
 * runs on [io], outside any protocol lock.
 */
class ScreenshotFlagSync(
    private val publisher: ProfilePublisher,
    private val deviceId: Int,
    private val logger: Logger? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Collects [screenshotsAllowed] until cancelled; returns immediately when this is not the primary device. */
    suspend fun follow(screenshotsAllowed: Flow<Boolean>) {
        if (deviceId != LinkedDevice.PRIMARY_DEVICE_ID) return
        screenshotsAllowed.distinctUntilChanged().conflate().collect { allowed ->
            try {
                withContext(io) { publisher.publishFlags(allowed) }
            } catch (e: CancellationException) {
                throw e
            } catch (
                // detekt TooGenericExceptionCaught: SQLCipher or I/O; a failed publish must not end the follower.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                logger?.error(TAG, "profile_flags_publish_failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "msgr.profile"
    }
}
