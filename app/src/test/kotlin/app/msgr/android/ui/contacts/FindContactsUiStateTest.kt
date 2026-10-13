package app.msgr.android.ui.contacts

import app.msgr.android.contacts.DiscoveryState
import app.msgr.core.discovery.DiscoveredContact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What Find contacts shows for each permission answer and run state (MSGR-2.8-ANDROID AC4). */
class FindContactsUiStateTest {
    @Test
    fun `without the permission it asks, then explains after a denial, whatever the run says`() {
        listOf(DiscoveryState.Idle, DiscoveryState.Running(1, 3), DiscoveryState.Failed).forEach { run ->
            assertEquals(FindContactsUi.Asking, uiState(permission = false, denied = false, run = run), "asking, $run")
            assertEquals(FindContactsUi.Denied, uiState(permission = false, denied = true, run = run), "denied, $run")
        }
    }

    @Test
    fun `with the permission it shows the run`() {
        val found = DiscoveredContact(PEER, "+15555550100")

        assertEquals(FindContactsUi.Running(0, 0), uiState(true, false, DiscoveryState.Idle), "idle")
        assertEquals(FindContactsUi.Running(2, 3), uiState(true, false, DiscoveryState.Running(2, 3)), "running")
        assertEquals(FindContactsUi.Failed, uiState(true, false, DiscoveryState.Failed), "failed")
        val done = uiState(true, false, DiscoveryState.Done(listOf(found), complete = false))
        val expected = FindContactsUi.Done(listOf(FindContactsMatch(PEER, "+15555550100", "+15555550100")), false)
        assertEquals(expected, done, "done")
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
    }
}
