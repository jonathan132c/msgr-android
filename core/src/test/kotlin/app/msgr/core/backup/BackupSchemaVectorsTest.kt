package app.msgr.core.backup

import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Quote
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.util.HexFormat

/**
 * docs/content-schema.md's "Secure backups" vectors (MSGR-9.2-ANDROID), the contract MSGR-9.3-IOS reproduces. This
 * reads THAT file (its path is passed by core/build.gradle.kts as msgr.contentSchema), so the doc, the key derivation,
 * the canonical string and the archive's line codec cannot drift apart.
 */
class BackupSchemaVectorsTest {
    private val hex = HexFormat.of()

    private val fences: Map<String, List<String>> by lazy {
        val path = checkNotNull(System.getProperty("msgr.contentSchema")) { "msgr.contentSchema is not set" }
        FENCE.findAll(File(path).readText(Charsets.UTF_8)).associate { it.groupValues[1] to it.groupValues[2].lines() }
    }

    private fun fence(name: String): List<String> = checkNotNull(fences[name]) { "no backup-vector=$name in the doc" }

    @Test
    fun `the doc's key vector derives exactly as documented`() {
        val fields = fence("keys").associate { line -> line.substringBefore(": ") to line.substringAfter(": ") }
        val key = checkNotNull(RecoveryKey.parse(fields.getValue("key"))) { "the documented key does not parse" }
        val keys = key.derive()

        assertEquals(fields.getValue("material"), hex.formatHex(key.bytes()), "material")
        assertEquals(fields.getValue("key"), key.display, "display")
        assertEquals(fields.getValue("backupId"), hex.formatHex(keys.backupId), "backupId")
        assertEquals(fields.getValue("authPublicKey"), hex.formatHex(keys.authPublicKey), "authPublicKey")
        assertEquals(fields.getValue("archiveKey"), hex.formatHex(keys.archiveKey), "archiveKey")
    }

    @Test
    fun `the doc's canonical string is what BackupAuth signs`() {
        val documented = fence("canonical").joinToString("\n")

        val canonical = BackupAuth.canonical(HttpMethod.GET, "/v1/backups/info", "1760000000000", ByteArray(0))

        assertEquals(documented, String(canonical, Charsets.UTF_8), "canonical string")
    }

    @Test
    fun `the doc's archive lines are exactly what the codec writes, and read back to the same records`() {
        val documented = fence("archive-lines")

        val written = RECORDS.map(BackupRecords::write)

        assertEquals(documented, written, "archive lines")
        val read = documented.map { checkNotNull(BackupRecords.read(it)) { "unreadable: $it" } }
        assertEquals(RECORDS, read, "read back")
    }

    private companion object {
        val FENCE = Regex("```[a-z]+ backup-vector=([a-z-]+)\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)
        const val A = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val B = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val T0 = 1_700_000_000_000L
        const val T1 = 1_700_000_120_000L
        const val WEEK = 604_800

        val PHOTO =
            AttachmentPointer(
                attachmentId = "5b0e4c1a-2f3d-4e6a-9b8c-7d1e0f2a3b4c",
                key = ByteArray(32) { 0x11 },
                nonce = ByteArray(12) { 0x22 },
                digest = ByteArray(32) { 0x33 },
                size = 48_213,
                contentType = "image/jpeg",
                width = 1600,
                height = 1200,
            )

        val RECORDS: List<BackupRecord> =
            listOf(
                BackupRecord.Header(1_760_000_000_000L, BackupTier.Free),
                BackupRecord.Conversation("c1", "direct", A, null, "Ana", pinned = true, muted = false, WEEK),
                BackupRecord.Conversation("g1", "group", null, "g1", "Team", pinned = false, muted = true, 0),
                BackupRecord.Message(
                    "c1",
                    B,
                    T1,
                    "Yes, reading it now.",
                    Quote(T0, A, "Did the draft agreement come through?"),
                    "read",
                    WEEK,
                    emptyList(),
                ),
                BackupRecord.Message("g1", A, T0, null, null, "delivered", null, listOf(PHOTO)),
                BackupRecord.Reaction("c1", T1, B, A, "👍"),
                BackupRecord.Pin("c1", T1, B),
            )
    }
}
