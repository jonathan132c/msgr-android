package app.msgr.android.ui.devices

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.messaging.LinkedDevices
import app.msgr.android.messaging.Messaging
import app.msgr.core.devices.DevicesResult
import app.msgr.core.devices.LinkedDevice
import kotlinx.coroutines.launch

/**
 * Settings → Privacy → Linked devices (MSGR-7.2-ANDROID) over [LinkedDevices]: GET /devices on entry (the cached list
 * shows meanwhile), Unlink → DELETE /devices/{id} after the screen's confirm dialog, and "Link a device" opens
 * [onLink] (the scanner). A failed call changes nothing and says so. [refresh] and [unlink] are the network seams.
 */
@Composable
fun LinkedDevicesRoute(
    onBack: () -> Unit,
    onLink: () -> Unit,
    refresh: suspend (Context) -> DevicesResult<List<LinkedDevice>>? = LinkedDevices::refresh,
    unlink: suspend (Context, Int) -> DevicesResult<Unit>? = LinkedDevices::unlink,
    clock: () -> Long = System::currentTimeMillis,
) {
    val context = LocalContext.current.applicationContext
    val devices by LinkedDevices.devices.collectAsState()
    var notice by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        val result = Messaging.guarded("devices_load_failed") { refresh(context) }
        if (result !is DevicesResult.Success) notice = R.string.devices_load_failed
    }
    val back = onBack
    val link = onLink
    val actions =
        object : LinkedDevicesActions {
            override fun onBack() = back()

            override fun onLink() = link()

            override fun onUnlink(device: LinkedDevice) {
                if (busy) return
                busy = true
                notice = null
                scope.launch {
                    val result = Messaging.guarded("devices_unlink_failed") { unlink(context, device.id) }
                    if (result !is DevicesResult.Success) notice = R.string.devices_unlink_failed
                    busy = false
                }
            }
        }
    LinkedDevicesScreen(
        state =
        LinkedDevicesUiState(
            devices = devices,
            now = clock(),
            notice = notice?.let { stringResource(it) },
            busy = busy,
        ),
        actions = actions,
    )
}
