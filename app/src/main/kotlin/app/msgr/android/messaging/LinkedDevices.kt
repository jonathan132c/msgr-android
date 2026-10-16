package app.msgr.android.messaging

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.devices.AccountSecrets
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.DeviceLinker
import app.msgr.core.devices.DevicesClient
import app.msgr.core.devices.DevicesResult
import app.msgr.core.devices.LinkResult
import app.msgr.core.devices.LinkedDevice
import app.msgr.core.devices.OwnDevices
import app.msgr.core.devices.ProvisioningTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * This account's linked devices (MSGR-7.2-ANDROID), process-wide: :core's [OwnDevices] over MsgrHttp — the list the
 * Linked devices screen and the Privacy row ("N of 5") follow, and the device ids MessageSender's sentSync batch
 * addresses ([ownDevices]). Refreshed on every app foreground, when the screen opens, and after a link or unlink.
 *
 * Every call first builds the messaging runtime ([Messaging.get]), which installs the device credential on MsgrHttp;
 * without a credential nothing is sent and the call returns null. HTTP runs on IO. [link] reads the identity key pair
 * from msgr.db's protocol store on its single-writer dispatcher (MsgrDb.withStore) and the profile key through the
 * profile store's hop; the pair lives only in [AccountSecrets] for the length of that one link, is zeroed when it ends
 * (MSGR-11.31), and never reaches the Logger.
 */
object LinkedDevices {
    private const val TAG = "msgr.devices"

    // detekt InjectDispatcher: a process-lifetime background trigger, like BlocksSync's.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client: DevicesClient = DefaultDevicesClient(MsgrHttp)

    /** The cached list and the sender's device ids. */
    val ownDevices: OwnDevices = OwnDevices(client)

    /** The last fetched list (null before the first), for the screens. */
    val devices: StateFlow<List<LinkedDevice>?> get() = ownDevices.devices

    /** Refreshes the list each time the whole app comes to the foreground (ProcessLifecycleOwner). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch { Messaging.guarded("devices_refresh_failed") { refresh(app) } }
            }
        }
    }

    /** GET /devices; null without a credential. */
    // detekt InjectDispatcher: the blocking HTTP leg belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun refresh(context: Context): DevicesResult<List<LinkedDevice>>? {
        Messaging.get(context) ?: return null
        return withContext(Dispatchers.IO) { ownDevices.refresh() }
    }

    /** DELETE /devices/{[deviceId]}, then the list drops it at once and is re-read; null without a credential. */
    // detekt InjectDispatcher: the blocking HTTP leg belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun unlink(
        context: Context,
        deviceId: Int,
    ): DevicesResult<Unit>? {
        Messaging.get(context) ?: return null
        val result = withContext(Dispatchers.IO) { client.unlink(deviceId) }
        if (result is DevicesResult.Success) {
            ownDevices.forget(deviceId)
            withContext(Dispatchers.IO) { ownDevices.refresh() }
        } else {
            MsgrLogger.warn(TAG, "unlink_failed")
        }
        return result
    }

    /**
     * Links the device [target] names (POST /devices/link-code, then PUT /provisioning/{address}); the list is
     * re-read after a success, and the device it added shows [name] (the confirm screen's "Device name", a local
     * label — the envelope carries no name; MSGR-11.31) until the server lists one for it. Null without a credential.
     */
    // detekt InjectDispatcher: the blocking HTTP leg belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun link(
        context: Context,
        target: ProvisioningTarget,
        name: String,
    ): LinkResult? {
        val runtime = Messaging.get(context) ?: return null
        val identityKeyPair = runtime.db.withStore { it.getIdentityKeyPair().serialize() }
        // MSGR-11.31: every ByteArray copy of the key pair is zeroed in a finally — the serialized buffer once
        // AccountSecrets holds its own copy (or the profile read failed), and AccountSecrets' copy when the link is
        // over, whichever way it ends. libsignal's IdentityKeyPair object and the base64 text in the sealed JSON are
        // not ByteArrays and stay until collected.
        val secrets =
            try {
                val profileKey = Messaging.storeWork { runtime.profiles.store.selfProfileKey() }
                AccountSecrets(runtime.selfAci, identityKeyPair, profileKey)
            } finally {
                identityKeyPair.fill(0)
            }
        val result = secrets.use { withContext(Dispatchers.IO) { DeviceLinker(client, MsgrLogger).link(target, it) } }
        if (result == LinkResult.Linked) withContext(Dispatchers.IO) { ownDevices.refreshAfterLink(name) }
        return result
    }
}
