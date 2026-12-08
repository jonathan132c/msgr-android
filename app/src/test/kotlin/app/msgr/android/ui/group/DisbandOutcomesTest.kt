package app.msgr.android.ui.group

import app.msgr.android.R
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.messaging.SendFailure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-33.3-ANDROID AC4: what Group info shows after a disband — the chat list for a group that is gone, "Only admins
 * can disband this group" for a 403, and "Couldn't disband the group. Try again." for everything else (two distinct
 * messages, never the generic problem dialog).
 */
class DisbandOutcomesTest {
    @Test
    fun `a 204 and a 404 both leave Group info`() {
        assertNull(DisbandOutcomes.error(GroupOutcome.Done), "a 204")
        assertNull(DisbandOutcomes.error(GroupFailure.NotFound), "a 404 (already wiped)")
    }

    @Test
    fun `a 403 is the admins-only message and no answer is the try-again message`() {
        assertEquals(DisbandError.Forbidden, DisbandOutcomes.error(GroupFailure.NotAllowed), "a 403")
        assertEquals(DisbandError.Failed, DisbandOutcomes.error(GroupFailure.NetworkUnavailable), "no answer")
        assertEquals(R.string.group_disband_forbidden, DisbandError.Forbidden.message, "the 403 message")
        assertEquals(R.string.group_disband_failed, DisbandError.Failed.message, "the network message")
    }

    @Test
    fun `any other refusal or a thrown action is the try-again message`() {
        val others =
            listOf(
                GroupFailure.Rejected(500),
                GroupFailure.InvalidResponse,
                GroupFailure.Undelivered(SendFailure.NetworkUnavailable),
                null,
            )
        others.forEach { assertEquals(DisbandError.Failed, DisbandOutcomes.error(it), "outcome $it") }
    }
}
