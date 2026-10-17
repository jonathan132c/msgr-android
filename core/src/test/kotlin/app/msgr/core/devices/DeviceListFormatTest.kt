package app.msgr.core.devices

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The Linked devices screen's rules (MSGR-7.2-ANDROID): the count, the unlink and link-more gates, "Last seen". */
class DeviceListFormatTest {
    private fun devices(count: Int) = (1..count).map { LinkedDevice(it, null, 0, 0) }

    @Test
    fun `N counts every device, the primary included`() {
        assertEquals(2, DeviceListFormat.count(devices(2)), "two devices")
    }

    @Test
    fun `only non-primary devices can be unlinked`() {
        val (primary, tablet) = devices(2)

        assertEquals(false, DeviceListFormat.canUnlink(primary), "primary")
        assertEquals(true, DeviceListFormat.canUnlink(tablet), "device 2")
    }

    @Test
    fun `linking stops at five devices`() {
        assertEquals(true, DeviceListFormat.canLinkMore(devices(4)), "four")
        assertEquals(false, DeviceListFormat.canLinkMore(devices(5)), "five")
    }

    @Test
    fun `last seen is bucketed by whole elapsed days`() {
        val now = 10 * DAY

        assertEquals(LastSeen.Today, DeviceListFormat.lastSeen(now - DAY + 1, now), "just under a day")
        assertEquals(LastSeen.Today, DeviceListFormat.lastSeen(now + DAY, now), "a future clock")
        assertEquals(LastSeen.Yesterday, DeviceListFormat.lastSeen(now - DAY, now), "one day")
        assertEquals(LastSeen.DaysAgo(3), DeviceListFormat.lastSeen(now - 3 * DAY - 5, now), "three days")
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}
