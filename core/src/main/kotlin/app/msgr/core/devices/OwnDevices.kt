package app.msgr.core.devices

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * This account's device list as last fetched (MSGR-7.2-ANDROID): what the Linked devices screen and the Privacy row
 * ("N of 5") show, and which own devices MessageSender's sentSync batch addresses. [refresh] is GET /devices; a failed
 * refresh keeps the last list. [deviceIds] is what the sender reads on every send — it fetches only when no refresh
 * was ever attempted, so a device that may not list (a linked one gets 403) costs one request per process, not one per
 * send.
 *
 * MSGR-11.31: the name typed on the link confirm screen is a local label ([refreshAfterLink]). The provisioning
 * envelope has no name field (docs/provisioning.md), so it never leaves this phone; it fills the name of the one device
 * the link added while the server lists that device without a name, and the server's name wins once it has one. Labels
 * live in memory for this process and are never logged (toString prints no name).
 *
 * Blocking ([refresh] does HTTP); thread-safe.
 */
class OwnDevices(
    private val client: DevicesClient,
) {
    private val current = MutableStateFlow<List<LinkedDevice>?>(null)

    @Volatile
    private var attempted = false

    private val refreshes = AtomicLong()

    private val labels = ConcurrentHashMap<Int, String>()

    /** The last fetched list (null before the first successful GET /devices), for screens to follow. */
    val devices: StateFlow<List<LinkedDevice>?> = current.asStateFlow()

    /** GET /devices; on success the list replaces the cached one. */
    fun refresh(): DevicesResult<List<LinkedDevice>> {
        attempted = true
        val result = client.list()
        if (result is DevicesResult.Success) {
            current.value = result.value.map(::labelled)
            refreshes.incrementAndGet()
        }
        return result
    }

    /**
     * GET /devices after a successful link, giving [label] (the confirm screen's "Device name") to the device the link
     * added: the one non-primary id that was not in the list before and that the server lists without a name. With no
     * such device — or more than one, so which is new is ambiguous — nothing is labelled. A blank label is ignored.
     */
    fun refreshAfterLink(label: String): DevicesResult<List<LinkedDevice>> {
        val before = current.value?.map { it.id }?.toSet().orEmpty()
        val result = refresh()
        val name = label.trim()
        if (result is DevicesResult.Success && name.isNotEmpty()) {
            val added = result.value.filter { !it.primary && it.id !in before && it.name.isNullOrBlank() }
            added.singleOrNull()?.let { device ->
                labels[device.id] = name
                current.value = current.value?.map(::labelled)
            }
        }
        return result
    }

    /**
     * How many GET /devices have succeeded — it moves even when the list reads the same, so MessageSender's memory of
     * a sibling that served no keys lasts one listing, not the process (MSGR-11.31).
     */
    fun generation(): Long = refreshes.get()

    /** Forgets [deviceId] and its label at once (after a 2xx DELETE), so the screens do not wait for a refresh. */
    fun forget(deviceId: Int) {
        labels.remove(deviceId)
        current.value = current.value?.filterNot { it.id == deviceId }
    }

    /** Every device id of the account, this one included; null while unknown (the first fetch is made here). */
    fun deviceIds(): List<Int>? {
        if (current.value == null && !attempted) refresh()
        return current.value?.map { it.id }
    }

    /** The server's row, with the local label as its name while the server gives none. */
    private fun labelled(device: LinkedDevice): LinkedDevice {
        val label = labels[device.id]
        return if (label != null && device.name.isNullOrBlank()) device.copy(name = label) else device
    }
}
