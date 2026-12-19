package app.msgr.core.messaging

import app.msgr.core.messaging.RawArrival.Companion.OWN
import app.msgr.core.messaging.RawArrival.Companion.PEER
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-3.22-ANDROID receive-path census: each peer document shape (the bytes a producer writes, as in
 * PeerDocumentShapesTest) is delivered through real libsignal sessions and the receiver's answer and every stored row's
 * kind are recorded, per path. The assertion is a whole table, so a failure prints what each shape did — which is how
 * the cause was named: an own-device document this build cannot read used to become a body-less "Unsupported message"
 * row in Note to Self.
 *
 * Decrypt failure (garbage ciphertext) is a different boundary and is asserted apart: no row at all.
 */
class UnreadableArrivalTest {
    private val now = 1_800_000_000_000L
    private val arrival = RawArrival { now }
    private val group by lazy { arrival.groupId }

    private fun cell(
        results: List<ReceiveResult>,
        rows: List<MessageRow>,
    ): String {
        val answers = results.joinToString("+") { it::class.simpleName.orEmpty() }
        return "$answers/${rows.joinToString("+") { it.kind.sql }}"
    }

    private fun unreadable(): Map<String, String> = mapOf(
        "readSync" to
            """{"kind":"readSync","targetAuthorAci":"$PEER","timestamp":1800000000500,"timestamps":[1],""" +
            """"type":"read","v":1}""",
        "deleteSync" to
            """{"kind":"deleteSync","targetAuthorAci":"$PEER","targetTimestamp":1,"timestamp":1800000000600,"v":1}""",
        "blockSync" to """{"blocked":true,"kind":"blockSync","peerAci":"$PEER","timestamp":1800000000700,"v":1}""",
        "privacySync" to
            """{"kind":"privacySync","linkPreviews":false,"readReceipts":false,"timestamp":1800000000900,""" +
            """"typingIndicators":true,"v":1}""",
        "snapshotRequest" to """{"kind":"snapshotRequest","timestamp":1800000001000,"v":1}""",
    )

    private fun groupCopies(): Map<String, String> {
        val inner = """{"body":"see you at 7","kind":"text","timestamp":1800000780000,"v":1}"""
        val tail = """"timestamp":1800000780000,"v":1}"""
        return mapOf(
            "iOS group sentSync" to """{"content":$inner,"groupId":"$group","kind":"sentSync",$tail""",
            "desktop groupSentSync" to """{"content":$inner,"groupId":"$group","kind":"groupSentSync",$tail""",
        )
    }

    @Test
    fun `from the own tablet nothing it sends becomes an Unsupported row anywhere`() {
        val table = mutableListOf<String>()
        for ((name, json) in unreadable() + groupCopies()) {
            val results = arrival.fromTablet(json)
            val self = arrival.directRows(OWN).filter { it.kind != MessageKind.Text }
            table += "$name -> ${cell(results, self)} group=${arrival.groupRows(group).map { it.kind.sql }}"
            arrival.phone.party.messages.deleteMessages(arrival.directRows(OWN).map { it.id })
            arrival.phone.party.messages.deleteMessages(arrival.groupRows(group).map { it.id })
        }

        assertEquals(
            listOf(
                "readSync -> Ignored/ group=[]",
                "deleteSync -> Ignored/ group=[]",
                "blockSync -> Ignored/ group=[]",
                "privacySync -> Ignored/ group=[]",
                "snapshotRequest -> Ignored/ group=[]",
                "iOS group sentSync -> Stored/ group=[text]",
                "desktop groupSentSync -> Stored/ group=[text]",
            ),
            table,
            "result / non-text Note to Self rows / group rows per own-tablet shape",
        )
    }

    @Test
    fun `from a peer an unreadable document still stores one Unsupported row in that peer's conversation`() {
        val table = mutableListOf<String>()
        for ((name, json) in unreadable()) {
            val results = arrival.fromPeer(json)
            val rows = arrival.directRows(PEER).filter { it.kind == MessageKind.Unsupported }
            table += "$name -> ${cell(results, rows)}"
            arrival.phone.party.messages.deleteMessages(rows.map { it.id })
        }

        assertEquals(
            unreadable().keys.map { "$it -> Unsupported/unsupported" },
            table,
            "result / Unsupported rows in the peer's conversation per peer shape",
        )
        val own = arrival.directRows(OWN)
        assertEquals(emptyList<MessageRow>(), own, "a peer's document must never reach Note to Self")
    }

    @Test
    fun `a decrypt failure is a different boundary from a decode rejection and stores no row`() {
        val results = arrival.garbageFromPeer()

        assertEquals(1, results.size, "results $results")
        assertEquals(true, results.single() is ReceiveResult.DecryptFailed, "garbage ciphertext answered $results")
        assertEquals(emptyList<MessageRow>(), arrival.directRows(PEER), "rows for the peer after a decrypt failure")
        assertEquals(emptyList<MessageRow>(), arrival.directRows(OWN), "rows for Note to Self after a decrypt failure")
    }
}
