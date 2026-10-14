package app.msgr.core.discovery

import app.msgr.core.settings.FindByNumber
import app.msgr.core.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Outcome of a [DiscoverabilitySync] call. */
sealed interface DiscoverabilityResult {
    /** The server accepted the value; find_by_number and its synced record now hold it. */
    data object Applied : DiscoverabilityResult

    /** Local and server already agree; nothing was sent. */
    data object InSync : DiscoverabilityResult

    /** The server did not accept it; the setting is unchanged and the next start retries. */
    data class Failed(
        val failure: DiscoveryFailure,
    ) : DiscoverabilityResult
}

/**
 * "Who can find me by number" against the server (MSGR-2.8-ANDROID AC3): [change] sends PUT /accounts/discoverability
 * {"byNumber": value == Everyone} first and writes find_by_number (and find_by_number_synced) only after the server
 * accepted it, so the screen never shows a value the server does not hold. [reconcile] runs once per start and pushes
 * find_by_number when it differs from the last value the server accepted — which covers installs that chose Nobody
 * before this ticket, when the setting was local only (the server's default is discoverable).
 *
 * The blocking HTTP call runs on [io]; the settings writes are suspend.
 */
class DiscoverabilitySync(
    private val client: DiscoveryClient,
    private val settings: Settings,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    /** Applies [value] on the server, then locally; a failure changes nothing. */
    suspend fun change(value: FindByNumber): DiscoverabilityResult {
        val result = withContext(io) { client.setDiscoverability(byNumber = value == FindByNumber.Everyone) }
        return when (result) {
            is DiscoveryResult.Success -> {
                settings.setFindByNumber(value)
                settings.setFindByNumberSynced(value)
                DiscoverabilityResult.Applied
            }
            is DiscoveryFailure -> DiscoverabilityResult.Failed(result)
        }
    }

    /** Pushes the local find_by_number when the server has not accepted it yet. */
    suspend fun reconcile(): DiscoverabilityResult {
        val local = settings.findByNumber.first()
        if (settings.findByNumberSynced.first() == local) return DiscoverabilityResult.InSync
        return change(local)
    }
}
