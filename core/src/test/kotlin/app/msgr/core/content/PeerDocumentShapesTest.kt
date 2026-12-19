package app.msgr.core.content

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-3.22-ANDROID: which documents the OTHER clients write does this build read? Every constant below is a
 * synthetic copy of the bytes a producer writes (msgr-ios docs/content-schema.md incl. "Group sent sync" and
 * Tests/Fixtures/linked-account-state-vectors.json; msgr-desktop messages-codec.ts encodeText and
 * group-sent-sync.ts groupSentText) — pasted, never read from a sibling repo at test time, and carrying no real
 * message text. The assertion names the decoded class (and the [Content.Unsupported] kind), so a failure prints the
 * one shape this build rejects.
 *
 * AC3: every peer text form still decodes to [Content.Text].
 */
class PeerDocumentShapesTest {
    private fun decoded(json: String): String = when (val content = ContentCodec.decodeJson(json)) {
        is Content.Unsupported -> "Unsupported(${content.kind})"
        else -> content::class.simpleName.orEmpty()
    }

    private fun assertShape(
        expected: String,
        name: String,
        json: String,
    ) = assertEquals(expected, decoded(json), "decoded class of the $name document")

    @Test
    fun `every iOS text form decodes to a text`() {
        // iOS writes sorted keys (ContentDocument canonical encoding).
        assertShape("Text", "iOS plain text", """{"body":"hello","kind":"text","timestamp":1800000000000,"v":1}""")
        assertShape(
            "Text",
            "iOS quote",
            """{"body":"re","kind":"text","quote":{"authorAci":"$ACI","text":"orig","timestamp":1799999999000},""" +
                """"timestamp":1800000000000,"v":1}""",
        )
        assertShape(
            "Text",
            "iOS expireTimerSeconds",
            """{"body":"hello","expireTimerSeconds":3600,"kind":"text","timestamp":1800000000000,"v":1}""",
        )
        assertShape(
            "Text",
            "iOS storyContext",
            """{"body":"hello","kind":"text","storyContext":{"authorAci":"$ACI","timestamp":1799999000000},""" +
                """"timestamp":1800000000000,"v":1}""",
        )
        assertShape(
            "Text",
            "iOS linkPreview",
            """{"body":"https://example.org","kind":"text",""" +
                """"linkPreview":{"title":"Example","url":"https://example.org"},"timestamp":1800000000000,"v":1}""",
        )
        assertShape(
            "Text",
            "iOS profileKey",
            """{"body":"hello","kind":"text","profileKey":"REREREREREREREREREREREREREREREREREREREREREQ=",""" +
                """"timestamp":1800000000000,"v":1}""",
        )
    }

    @Test
    fun `every desktop text form decodes to a text`() {
        // msgr-desktop canonicalJson: sorted keys; blockScreenshotters written only when true.
        assertShape(
            "Text",
            "desktop quote and storyContext",
            """{"body":"re","kind":"text","quote":{"authorAci":"$ACI","text":"orig","timestamp":1799999999000},""" +
                """"storyContext":{"authorAci":"$ACI","timestamp":1799999000000},"timestamp":1800000000000,"v":1}""",
        )
        assertShape(
            "Text",
            "desktop blockScreenshotters",
            """{"blockScreenshotters":true,"body":"hello","kind":"text","timestamp":1800000000000,"v":1}""",
        )
    }

    @Test
    fun `an iOS 1 to 1 sentSync decodes to a sentSync`() {
        assertShape(
            "SentSync",
            "iOS sentSync",
            """{"content":{"body":"there","kind":"text","timestamp":1800000000000,"v":1},"destinationAci":"$ACI",""" +
                """"kind":"sentSync","timestamp":1800000000000,"v":1}""",
        )
    }

    @Test
    fun `an iOS group sentSync names the group and decodes to a group sent copy`() {
        assertShape(
            "GroupSentSync",
            "iOS Group sent sync",
            """{"content":{"body":"see you at 7","kind":"text","timestamp":1800000780000,"v":1},""" +
                """"groupId":"$GROUP","kind":"sentSync","timestamp":1800000780000,"v":1}""",
        )
    }

    @Test
    fun `a desktop groupSentSync decodes to a group sent copy`() {
        assertShape(
            "GroupSentSync",
            "desktop groupSentSync",
            """{"content":{"body":"see you at 7","kind":"text","timestamp":1800000780000,"v":1},""" +
                """"groupId":"$GROUP","kind":"groupSentSync","timestamp":1800000780000,"v":1}""",
        )
    }

    @Test
    fun `the iOS account-state and linked-state kinds this build does not read stay Unsupported`() {
        // This build reads none of these; from the own aci MessageReceiver acknowledges them (MSGR-3.22-ANDROID).
        assertShape(
            "Unsupported(readSync)",
            "iOS readSync",
            """{"kind":"readSync","targetAuthorAci":"$ACI","timestamp":1800000000500,"timestamps":[1800000000000],""" +
                """"type":"read","v":1}""",
        )
        assertShape(
            "Unsupported(deleteSync)",
            "iOS deleteSync",
            """{"kind":"deleteSync","targetAuthorAci":"$ACI","targetTimestamp":1800000000001,""" +
                """"timestamp":1800000000600,"v":1}""",
        )
        assertShape(
            "Unsupported(blockSync)",
            "iOS blockSync",
            """{"blocked":true,"kind":"blockSync","peerAci":"$ACI","timestamp":1800000000700,"v":1}""",
        )
        assertShape(
            "Unsupported(folderSync)",
            "iOS folderSync",
            """{"folders":[{"id":"11111111-2222-4333-8444-555555555555","memberAcis":["$ACI"],"memberGroupIds":[],""" +
                """"name":"Work"}],"kind":"folderSync","timestamp":1800000000800,"v":1}""",
        )
        assertShape(
            "Unsupported(privacySync)",
            "iOS privacySync",
            """{"defaultTimerSeconds":3600,"kind":"privacySync","linkPreviews":false,"readReceipts":false,""" +
                """"timestamp":1800000000900,"typingIndicators":true,"v":1}""",
        )
        assertShape(
            "Unsupported(snapshotRequest)",
            "iOS snapshotRequest",
            """{"kind":"snapshotRequest","timestamp":1800000001000,"v":1}""",
        )
    }

    @Test
    fun `a sentSync whose group id is present but unsafe is unreadable as a whole`() {
        assertShape(
            "Unsupported(sentSync)",
            "sentSync with an unsafe groupId",
            """{"content":{"body":"x","kind":"text","timestamp":1,"v":1},"groupId":"../x","kind":"sentSync",""" +
                """"timestamp":1,"v":1}""",
        )
    }

    private companion object {
        const val ACI = "6f1c2b9e-8d3a-4c57-9e21-0a4b5c6d7e8f"
        const val GROUP = "0f7a2b8e-6c1d-4f3a-9b2e-5d4c3b2a1f00"
    }
}
