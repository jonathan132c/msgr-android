package app.msgr.core.devices

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * This account's device list as last fetched (MSGR-7.2-ANDROID): what the Linked devices screen and the Privacy row
 * ("N of 5") show, and which own devices MessageSender's sentSync batch addresses. [refresh] is GET /devices; a failed
 * refresh keeps the last list. [deviceIds] is what the sender reads on every send — it fetches only when no refresh
 * was ever attempted, so a device that may not list (a linked one gets 403) costs one request per process, not one per
 * send.
 *
 * Blocking ([refresh] does HTTP); thread-safe.
 */
class OwnDevices(
    private val client: DevicesClient,
) {
    private val current = MutableStateFlow<List<LinkedDevice>?>(null)

    @Volatile
    private var attempted = false

    /** The last fetched list (null before the first successful GET /devices), for screens to follow. */
    val devices: StateFlow<List<LinkedDevice>?> = current.asStateFlow()

    /** GET /devices; on success the list replaces the cached one. */
    fun refresh(): DevicesResult<List<LinkedDevice>> {
        attempted = true
        val result = client.list()
        if (result is DevicesResult.Success) current.value = result.value
        return result
    }

    /** Forgets [deviceId] at once (after a 2xx DELETE), so the screens do not wait for the next refresh. */
    fun forget(deviceId: Int) {
        current.value = current.value?.filterNot { it.id == deviceId }
    }

    /** Every device id of the account, this one included; null while unknown (the first fetch is made here). */
    fun deviceIds(): List<Int>? {
        if (current.value == null && !attempted) refresh()
        return current.value?.map { it.id }
    }
}
