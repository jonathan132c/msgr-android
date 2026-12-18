package app.msgr.core.screenshots

import app.msgr.core.content.Content
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.screenshots.ScreenshotFlow.T
import app.msgr.core.screenshots.ScreenshotFlow.policyRows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-33.9-ANDROID AC6 over [FakeRelay][app.msgr.core.messaging.FakeRelay]: the 1:1 system rows. A (device 1 and a
 * linked device 2) turns the switch on; B (who knows A as Mara) receives policies and texts. Each clause is one test.
 */
class ScreenshotPolicyRowsTest {
    private val pair = ScreenshotPair(peerTitle = "Mara")

    private fun sentence(row: MessageRow): String {
        val required = ScreenshotPrivacy.requiredOf(row.body)
        return ScreenshotPrivacy.sentence(row.kind, required, name = null)
    }

    private fun bRows() = policyRows(pair.b, pair.bChat.id)

    private fun bSentences(): List<String> = bRows().map {
        ScreenshotPrivacy.sentence(it.kind, ScreenshotPrivacy.requiredOf(it.body), "Mara")
    }

    @Test
    fun `turning the switch on leaves one You row on this device and, through sentSync, on the linked one`() {
        pair.outbox.changeScreenshotPolicy(pair.aChat.id, ScreenshotFlow.B, required = true)
        pair.runOutbox()

        pair.a2.pump()

        val own = policyRows(pair.a1, pair.aChat.id)
        assertEquals(listOf("You required screenshot blocking"), own.map(::sentence), "device 1 rows")
        assertEquals(
            "You required screenshot blocking",
            pair.a1.messages.conversation(pair.aChat.id)?.previewText,
            "device 1 chat-list preview",
        )
        val linked = policyRows(pair.a2, pair.a2Chat.id)
        assertEquals(listOf("You required screenshot blocking"), linked.map(::sentence), "device 2 rows")
        assertEquals(true, pair.a2.screenshots.mine(ScreenshotFlow.B), "device 2 learned the requirement")
    }

    @Test
    fun `a newer true from Mara leaves one row naming her, and a newer false one saying she stopped`() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, true), T + 1_000)
        pair.b.pump()
        assertEquals(listOf("Mara requires screenshot blocking"), bSentences(), "after the true")
        assertEquals(
            "Mara requires screenshot blocking",
            pair.b.messages.conversation(pair.bChat.id)?.previewText,
            "chat-list preview shows the row text",
        )

        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, false), T + 2_000)
        pair.b.pump()

        assertEquals(
            listOf("Mara requires screenshot blocking", "Mara stopped requiring screenshot blocking"),
            bSentences(),
            "after the false",
        )
    }

    @Test
    fun `a stale document inserts no row`() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, true), T + 2_000)
        pair.b.pump()

        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, false), T + 1_000)
        pair.b.pump()

        assertEquals(1, bRows().size, "rows after a stale document: ${bSentences()}")
    }

    @Test
    fun `an unchanged value at a newer timestamp inserts no row`() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, true), T + 1_000)
        pair.b.pump()

        pair.sendFromA(Content.ScreenshotPolicy(T + 2_000, true), T + 2_000)
        pair.b.pump()

        assertEquals(1, bRows().size, "rows after an unchanged document: ${bSentences()}")
    }

    @Test
    fun `a text that relearns the requirement adds only its own row`() {
        pair.sendFromA(Content.Text(T + 1_000, "hi", blockScreenshotters = true), T + 1_000)
        pair.b.pump()

        val rows = pair.b.messages.messages(pair.bChat.id)
        assertEquals(listOf(MessageKind.Text), rows.map { it.kind }, "rows after a relearning text: $rows")
        assertEquals(true, pair.b.screenshots.theirs(ScreenshotFlow.A), "the text did not relearn")
    }

    @Test
    fun `a first false from a chat with nothing stored inserts no row`() {
        pair.sendFromA(Content.ScreenshotPolicy(T + 1_000, false), T + 1_000)
        pair.b.pump()

        assertEquals(0, bRows().size, "rows for a first false: ${bSentences()}")
    }
}
