package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.screenshots.ScreenshotFlow.A
import app.msgr.core.screenshots.ScreenshotFlow.T
import app.msgr.core.screenshots.ScreenshotFlow.policyRows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-33.9-ANDROID AC2 over [FakeRelay][app.msgr.core.messaging.FakeRelay] and real libsignal sessions: Mara (A)
 * requires blocking of B. A policy older than the stored one leaves it unchanged; a text without the field keeps a
 * stored true. The two are different refusals — staleness is a timestamp rule, absence is a no-op at any timestamp.
 */
class ScreenshotPolicyReceiveTest {
    private val pair = ScreenshotPair()
    private val b = pair.b

    /** B holds `theirs(A) = true` as of T + 2000. */
    private fun givenStoredTrue() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, true), T + 2_000)
        val results = b.pump()
        assertEquals(listOf<ReceiveResult>(ReceiveResult.ScreenshotPolicyUpdated), results, "setup: $results")
    }

    private fun stored() = b.screenshots.requirement(A, RequirementDirection.Theirs)

    @Test
    fun `an older policy leaves the stored requirement unchanged, ignored with no row`() {
        givenStoredTrue()
        val rows = policyRows(b, pair.bChat.id).size

        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, false), T + 1_000)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results $results")
        assertEquals(StoredRequirement(true, T + 2_000), stored(), "stored after the older document")
        assertEquals(rows, policyRows(b, pair.bChat.id).size, "an older document inserted a row")
    }

    @Test
    fun `a policy at the stored timestamp is stale too`() {
        givenStoredTrue()

        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, false), T + 2_000)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results $results")
        assertEquals(StoredRequirement(true, T + 2_000), stored(), "stored after an equal-timestamp document")
    }

    @Test
    fun `a text without the field keeps a stored true, and is stored as an ordinary text`() {
        givenStoredTrue()

        pair.sendFromA(Content.Text(T + 3_000, "hello"), T + 3_000)
        val results = b.pump()

        assertTrue(results.single() is ReceiveResult.Stored, "results $results")
        assertEquals(StoredRequirement(true, T + 2_000), stored(), "a field-less text moved the requirement")
        assertEquals(1, b.messages.messages(pair.bChat.id).count { it.kind == MessageKind.Text }, "the text row")
    }

    @Test
    fun `a text carrying true relearns a lost requirement without a row, and a stale one does not`() {
        pair.sendFromA(Content.Text(T + 1_000, "hi", blockScreenshotters = true), T + 1_000)
        b.pump()

        assertTrue(b.screenshots.theirs(A), "the text did not relearn the requirement")
        assertEquals(emptyList<Any>(), policyRows(b, pair.bChat.id), "a relearning text inserted a policy row")

        // A newer OFF policy, then an older text still in flight: it must not bring the requirement back.
        pair.sendFromA(Content.ScreenshotPolicy(T + 5_000, false), T + 5_000)
        pair.sendFromA(Content.Text(T + 4_000, "late", blockScreenshotters = true), T + 4_000)
        b.pump()

        assertFalse(b.screenshots.theirs(A), "a late text re-asserted a requirement a newer document turned off")
    }

    @Test
    fun `the peer's policy never touches this account's own requirement`() {
        b.screenshots.applyRequirement(A, RequirementDirection.Mine, true, T)

        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, true), T + 1_000)
        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, false), T + 2_000)
        b.pump()

        assertTrue(b.screenshots.mine(A), "the peer's documents cleared this account's requirement")
        assertFalse(b.screenshots.theirs(A), "the peer's own requirement after on then off")
    }

    @Test
    fun `a ciphertext that does not decrypt leaves the store untouched`() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, true), T + 1_000)
        val envelope = pair.relay.drain(ScreenshotFlow.B, 1).single()
        val flipped = envelope.content.toCharArray().also { it[it.size / 2] = if (it[it.size / 2] == 'A') 'B' else 'A' }

        val result = b.receiver.process(envelope.copy(content = String(flipped)))

        assertTrue(result is ReceiveResult.DecryptFailed, "result $result")
        assertEquals(null, stored(), "a corrupt document changed the store")
    }

    @Test
    fun `a policy from an account with no chat is ignored and creates nothing`() {
        val lone = Party("00000000-0000-4000-8000-000000000099", pair.relay, { pair.now })

        lone.sender.send(ScreenshotFlow.B, Content.ScreenshotPolicy(T + 1, true), T + 1)
        val results = b.pump()

        assertEquals(listOf<ReceiveResult>(ReceiveResult.Ignored), results, "results $results")
        assertEquals(null, b.screenshots.requirement(lone.aci, RequirementDirection.Theirs), "a stranger's state")
        assertEquals(null, b.messages.findDirectConversation(lone.aci), "a stranger's policy created a chat")
    }
}
