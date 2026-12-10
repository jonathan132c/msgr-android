package app.msgr.android.ui.profile

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.devices.LinkedDevice
import app.msgr.core.profile.ScreenshotWarning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The accounts whose avatars carry the screenshot warning dot (MSGR-33.6-ANDROID), for MsgrNavHost to provide as
 * `LocalScreenshotWarnings` once: msgr.db's [ProfileDao.screenshotWarnings] (the stored peer flags, re-read after every
 * profile write, so a fetch that flips a flag shows or removes the dot without reopening a screen) plus, on the
 * PRIMARY device only, this account itself while Block screenshots is off — that setting is the very flag this phone
 * publishes. A linked device has no stored flag for itself, so its own avatar shows none. Starts empty and stays empty
 * when msgr.db cannot be opened (logged as an event), so no avatar shows a dot it cannot vouch for.
 */
@Composable
fun rememberScreenshotWarnings(): Set<String> {
    val context = LocalContext.current.applicationContext
    val warnings by produceState(initialValue = emptySet<String>(), context) {
        val sources = openSources(context) ?: return@produceState
        combine(sources.peers, sources.own) { peers, own -> if (own == null) peers else peers + own }
            .distinctUntilChanged()
            .collect { value = it }
    }
    return warnings
}

/** The two flows the dot set is made of: stored peer flags, and this account's own aci while it allows screenshots. */
private class WarningSources(
    val peers: Flow<Set<String>>,
    val own: Flow<String?>,
)

// detekt InjectDispatcher: the credential read is Keystore IPC plus disk, which belongs on IO.
@Suppress("InjectDispatcher")
private suspend fun openSources(context: Context): WarningSources? = try {
    val credentials = withContext(Dispatchers.IO) { DeviceCredentialStore.get(context).load() }
    val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
    val own: Flow<String?> =
        if (credentials?.deviceId == LinkedDevice.PRIMARY_DEVICE_ID) {
            db.privacy.blockScreenshots.map { blocked -> credentials.aci.takeIf { ScreenshotWarning.shows(!blocked) } }
        } else {
            flowOf(null)
        }
    WarningSources(db.profiles.screenshotWarnings, own)
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "screenshot_warnings_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.profile"
