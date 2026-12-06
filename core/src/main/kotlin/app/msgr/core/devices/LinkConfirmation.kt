package app.msgr.core.devices

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The confirm step every desktop link goes through (MSGR-31.13-ANDROID), so a planted code cannot link silently:
 * holding a scanned [target] sends nothing; only [confirm] — the confirm sheet's "Link this device" — runs [link]
 * (POST /devices/link-code, then PUT /provisioning/{address}), at most once at a time. The target stays in memory only.
 */
class LinkConfirmation(
    val target: ProvisioningTarget,
    private val link: suspend (ProvisioningTarget, String) -> LinkResult?,
) {
    private val running = AtomicBoolean(false)

    /** Whether a confirmed link is in flight. */
    val busy: Boolean get() = running.get()

    /**
     * Links [target] under the typed device [name]; null when a confirm is already running (a second tap sends nothing
     * more) or the link itself answered nothing.
     */
    suspend fun confirm(name: String): LinkResult? {
        if (!running.compareAndSet(false, true)) return null
        return try {
            link(target, name)
        } finally {
            running.set(false)
        }
    }
}
