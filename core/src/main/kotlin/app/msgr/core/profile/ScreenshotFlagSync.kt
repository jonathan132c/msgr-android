package app.msgr.core.profile

import app.msgr.core.settings.PrivacySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * Which device writes the screenshot flag, and when (MSGR-33.6-ANDROID): only the PRIMARY device (deviceId 1) publishes
 * it, from its own Block screenshots setting, at launch and on every change; a linked device never writes it. Pure and
 * free of Android, so the rule and the follower unit-test on the JVM.
 */
object ScreenshotFlagSync {
    /** The primary device's id; any other id is a linked device. */
    const val PRIMARY_DEVICE_ID = 1

    /**
     * The flag [deviceId] may publish for [blockScreenshots]: true = screenshots allowed (the setting is off), false =
     * blocked, null = not this device's to write (linked) or the setting unreadable. Null omits the key from the PUT.
     */
    fun flagFor(
        deviceId: Int,
        blockScreenshots: Boolean?,
    ): Boolean? = if (deviceId != PRIMARY_DEVICE_ID) null else blockScreenshots?.not()

    /**
     * Calls [onBlockScreenshots] with the stored Block screenshots value once at start (the launch publish) and again
     * on every change, in [scope]. A linked device ([deviceId] other than the primary's) collects nothing at all.
     * [privacy] is the runtime's one shared settings follower, so this opens no second subscription to the table.
     */
    fun follow(
        privacy: Flow<PrivacySettings>,
        deviceId: Int,
        onBlockScreenshots: (Boolean) -> Unit,
        scope: CoroutineScope,
    ): Job {
        if (deviceId != PRIMARY_DEVICE_ID) return Job().also { it.complete() }
        return privacy
            .map { it.blockScreenshots }
            .distinctUntilChanged()
            .onEach(onBlockScreenshots)
            .launchIn(scope)
    }
}
