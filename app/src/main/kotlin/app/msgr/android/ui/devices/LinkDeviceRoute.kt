package app.msgr.android.ui.devices

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.R
import app.msgr.android.messaging.LinkedDevices
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.devices.LinkConfirmation
import app.msgr.core.devices.LinkResult
import app.msgr.core.devices.ProvisioningQr
import app.msgr.core.devices.ProvisioningQrResult
import app.msgr.core.devices.ProvisioningTarget
import kotlinx.coroutines.launch

/**
 * Privacy → Linked devices → "Link a device" (MSGR-7.2-ANDROID): the scanner, then — on a code [ProvisioningQr] accepts
 * — the confirm screen under [SecureWindow] (FLAG_SECURE). "Link this device" runs [link] (POST /devices/link-code,
 * then PUT /provisioning/{address} with the envelope); success calls [onLinked], a 409 shows "You already have 5
 * devices", any other failure returns to the viewfinder and asks for a fresh code (the old target is dropped, so a
 * retry never re-sends to it). The scanned target stays in this composition's memory only — never in a route argument,
 * never logged.
 *
 * The device name defaults to "New device"; what the user types is handed to [link] with the target (MSGR-11.31). The
 * contract's envelope has no name field, so it stays on this phone as the linked device's label in the list until the
 * server lists a name the new device registered with (PUT /devices/link).
 *
 * [scanner] is the viewfinder slot: production passes [LinkDeviceScanner] bound to [lifecycleOwner]; tests pass one
 * that hands payloads to its callback.
 */
@Composable
fun LinkDeviceRoute(
    onBack: () -> Unit,
    onLinked: () -> Unit,
    lifecycleOwner: LifecycleOwner,
    scanner: @Composable (onScanned: (String) -> Unit) -> Unit = { LinkDeviceScanner(lifecycleOwner, it) },
    link: suspend (Context, ProvisioningTarget, String) -> LinkResult? = LinkedDevices::link,
) {
    val context = LocalContext.current.applicationContext
    var target by remember { mutableStateOf<ProvisioningTarget?>(null) }
    var invalid by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val scanned = target
    if (scanned == null) {
        LinkDeviceScanScreen(invalid = invalid, notice = notice?.let { stringResource(it) }, onBack = onBack) {
            scanner { text ->
                // Only the first link code counts; anything else keeps the viewfinder open and says why.
                if (target == null) {
                    when (val result = ProvisioningQr.parse(text)) {
                        is ProvisioningQrResult.Parsed -> {
                            notice = null
                            target = result.target
                        }
                        ProvisioningQrResult.Invalid -> invalid = true
                    }
                }
            }
        }
    } else {
        val confirmation = remember(scanned) { LinkConfirmation(scanned) { t, name -> link(context, t, name) } }
        LinkDeviceConfirm(
            confirmation = confirmation,
            onLinked = onLinked,
            // A fresh code carries a new address and key, so a retry must rescan: back to the viewfinder, which shows
            // the notice until the next scan.
            onRescan = { failure ->
                notice = failure
                invalid = false
                target = null
            },
            onCancel = onBack,
        )
    }
}

/**
 * The confirm step every device link takes (MSGR-7.2-ANDROID; reused by the chat-list camera's QR chip,
 * MSGR-31.13-ANDROID): [LinkDeviceConfirmScreen] under [SecureWindow] over [confirmation], which sends nothing until
 * "Link this device". Success calls [onLinked]; a 409 shows "You already have 5 devices" here; any other failure hands
 * [onRescan] the notice to show, since a retry needs a fresh code. The typed device name defaults to "New device".
 */
@Composable
fun LinkDeviceConfirm(
    confirmation: LinkConfirmation,
    onLinked: () -> Unit,
    onRescan: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    SecureWindow()
    val defaultName = stringResource(R.string.link_device_name_default)
    var name by remember { mutableStateOf(defaultName) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LinkDeviceConfirmScreen(
        state = LinkConfirmUiState(name = name, notice = notice?.let { stringResource(it) }, busy = busy),
        onNameChange = { name = it },
        onConfirm = {
            if (!busy) {
                busy = true
                notice = null
                scope.launch {
                    val result = Messaging.guarded("link_failed") { confirmation.confirm(name) }
                    busy = false
                    when (result) {
                        LinkResult.Linked -> onLinked()
                        LinkResult.LimitReached -> notice = R.string.link_limit_reached
                        else -> onRescan(R.string.link_failed)
                    }
                }
            }
        },
        onCancel = onCancel,
    )
}
