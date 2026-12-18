package app.msgr.android.ui.profile

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.profile.AvatarImage
import app.msgr.android.ui.nav.rememberBlockScreenshots
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.PublishResult
import app.msgr.core.profile.ScreenshotFlagSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Settings → Profile wired to the messaging runtime (MSGR-2.8-ANDROID): it loads the published profile from msgr.db
 * and the cached avatar, takes a photo from the system picker (no storage permission) through [AvatarImage] —
 * re-encoded, location-free, small enough to encrypt under 1 MiB — and Save encrypts and publishes on [io] through
 * ProfilePublisher, which records the profile locally only after the server accepted it. Nothing is editable until
 * the load finished, so it can never overwrite typed text; a failed load says so and leaves Save off rather than
 * letting it do nothing (MSGR-11.24-ANDROID). The screen shows the user's own data, so it is always FLAG_SECURE;
 * nothing typed is saveable state and only constant event names are logged.
 */
@Composable
fun ProfileRoute(
    onBack: () -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    SecureWindow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var runtime by remember { mutableStateOf<MessagingRuntime?>(null) }
    var name by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var avatar by remember { mutableStateOf<ImageBitmap?>(null) }
    var change by remember { mutableStateOf<AvatarChange>(AvatarChange.Keep) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var unavailable by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = load(context, io)
        if (loaded == null) {
            unavailable = true
            notice = R.string.profile_load_failed
        } else {
            runtime = loaded.runtime
            name = loaded.name
            about = loaded.about
            avatar = loaded.avatar
        }
        loading = false
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch {
                    val jpeg = withContext(io) { prepare(context, uri) }
                    if (jpeg == null) {
                        notice = R.string.profile_photo_failed
                    } else {
                        change = AvatarChange.Set(jpeg)
                        avatar = AvatarImage.decode(jpeg)?.asImageBitmap()
                        notice = null
                    }
                }
            }
        }

    val actions =
        object : ProfileActions {
            override fun onBack() = onBack()

            override fun onName(value: String) {
                name = value
                notice = null
            }

            override fun onAbout(value: String) {
                about = value
                notice = null
            }

            override fun onChoosePhoto() {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }

            override fun onRemovePhoto() {
                change = AvatarChange.Remove
                avatar = null
            }

            override fun onSave() {
                val target = runtime
                if (target == null) {
                    // Save is off until a load succeeded; should a tap still land, say why rather than doing nothing.
                    notice = if (loading) R.string.profile_loading else R.string.profile_load_failed
                    return
                }
                if (busy) return
                busy = true
                notice = null
                val (savedName, savedAbout, savedChange) = Triple(name.trim(), about.trim(), change)
                scope.launch {
                    val result = publish(target, savedName, savedAbout, savedChange, io)
                    if (result == PublishResult.Published) change = AvatarChange.Keep
                    notice = if (result == PublishResult.Published) R.string.profile_saved else R.string.profile_failed
                    busy = false
                }
            }
        }
    ProfileScreen(
        state =
        ProfileUiState(
            name = name,
            about = about,
            avatar = avatar,
            busy = busy,
            notice = notice?.let { stringResource(it) },
            loading = loading,
            unavailable = unavailable,
            screenshotsAllowed = rememberOwnScreenshotsAllowed(io),
        ),
        actions = actions,
    )
}

/** What the screen opens with. */
private class Loaded(
    val runtime: MessagingRuntime,
    val name: String,
    val about: String,
    val avatar: ImageBitmap?,
)

private suspend fun load(
    context: Context,
    io: CoroutineDispatcher,
): Loaded? = guarded("profile_load_failed") {
    val runtime = Messaging.get(context) ?: return@guarded null
    val self = runtime.db.profiles.selfProfileAsync()
    val avatar =
        withContext(io) {
            runtime.profiles.avatars.read(runtime.selfAci)?.let(AvatarImage::decode)?.asImageBitmap()
        }
    Loaded(runtime, self?.name.orEmpty(), self?.about.orEmpty(), avatar.takeIf { self?.avatarKey != null })
}

/**
 * Whether the user's own avatar shows the warning dot peers see (MSGR-33.6-ANDROID): this device's Block screenshots
 * setting off, and only on the primary device (the id from the stored credential, read on [io]), whose setting is the
 * published flag. False until both have been read, so an unread setting never shows a dot.
 */
@Composable
private fun rememberOwnScreenshotsAllowed(io: CoroutineDispatcher): Boolean {
    val context = LocalContext.current.applicationContext
    val deviceId by produceState<Int?>(initialValue = null, context) {
        value = guarded("own_device_id_failed") {
            withContext(io) { DeviceCredentialStore.get(context).load()?.deviceId }
        }
    }
    val blockScreenshots = rememberBlockScreenshots()
    return deviceId?.let { ScreenshotFlagSync.flagFor(it, blockScreenshots) } == true
}

private suspend fun publish(
    runtime: MessagingRuntime,
    name: String,
    about: String,
    change: AvatarChange,
    io: CoroutineDispatcher,
): PublishResult? = guarded("profile_publish_failed") {
    val result = withContext(io) { runtime.profiles.publish(name, about, change) }
    if (result != PublishResult.Published) MsgrLogger.warn(LOG_TAG, "profile_publish_refused")
    result
}

private fun prepare(
    context: Context,
    uri: Uri,
): ByteArray? = try {
    AvatarImage.prepare { context.contentResolver.openInputStream(uri) ?: throw IOException("unreadable") }
} catch (_: IOException) {
    MsgrLogger.warn(LOG_TAG, "avatar_prepare_failed")
    null
} catch (_: SecurityException) {
    MsgrLogger.warn(LOG_TAG, "avatar_prepare_failed")
    null
}

/** Logs a failure as an event and returns null; never rethrows anything but cancellation. */
private suspend fun <T> guarded(
    event: String,
    block: suspend () -> T?,
): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: SQLCipher, Keystore or I/O; shown as a notice, never thrown at the screen.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, event, e)
    null
}

private const val LOG_TAG = "msgr.profile"
