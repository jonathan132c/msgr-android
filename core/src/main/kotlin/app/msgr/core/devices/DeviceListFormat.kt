package app.msgr.core.devices

/** How long ago a device was last seen, in whole days; :app turns it into "Last seen <relative>" text. */
sealed interface LastSeen {
    /** Within the last 24 hours (or a clock that says the future). */
    data object Today : LastSeen

    /** 24 to 48 hours ago. */
    data object Yesterday : LastSeen

    /** [days] (2 or more) whole days ago. */
    data class DaysAgo(
        val days: Long,
    ) : LastSeen
}

/**
 * The Linked devices screen's rules (MSGR-7.2-ANDROID), pure so they unit-test on the JVM: the "N of 5" count, which
 * rows may be unlinked, whether "Link a device" is still allowed, and the relative "Last seen" bucket. The sentences
 * themselves are :app string resources.
 */
object DeviceListFormat {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** N in "Linked devices N of 5": every device of the account, the primary included. */
    fun count(devices: List<LinkedDevice>): Int = devices.size

    /** False at [LinkedDevice.MAX_DEVICES]: "Link a device" is disabled with "Limit reached". */
    fun canLinkMore(devices: List<LinkedDevice>): Boolean = devices.size < LinkedDevice.MAX_DEVICES

    /** True for every row with an Unlink action: any device but the primary. */
    fun canUnlink(device: LinkedDevice): Boolean = !device.primary

    /** [lastSeen] relative to [now] (both epoch ms), in whole elapsed days. */
    fun lastSeen(
        lastSeen: Long,
        now: Long,
    ): LastSeen {
        val days = (now - lastSeen).coerceAtLeast(0) / DAY_MS
        return when (days) {
            0L -> LastSeen.Today
            1L -> LastSeen.Yesterday
            else -> LastSeen.DaysAgo(days)
        }
    }
}
