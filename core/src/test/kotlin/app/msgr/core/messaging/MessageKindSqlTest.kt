package app.msgr.core.messaging

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-3.22-ANDROID, the ticket's cause (b) — "messages.kind holds a value this build's MessageKind does not list" —
 * falsified from this side: every kind a writer can store (a [MessageKind.sql]) reads back as itself, and only a value
 * NO build of this enum writes falls back to [MessageKind.Unsupported]. Every writer stores `row.kind.sql` (MessageDao,
 * the backup restore through [MessageRow]), so a listed value is the only one this build can produce; an unlisted one
 * could only come from a NEWER build's row read after a downgrade, which the evidence doc records as not the cause.
 */
class MessageKindSqlTest {
    @Test
    fun `every kind this build can store reads back as itself`() {
        for (kind in MessageKind.entries) {
            assertEquals(kind, MessageKind.fromSql(kind.sql), "fromSql(${kind.sql})")
        }
    }

    @Test
    fun `the stored values are distinct, so no listed kind can read back as another`() {
        val values = MessageKind.entries.map { it.sql }
        assertEquals(values.size, values.toSet().size, "duplicate sql values in $values")
        assertTrue(values.all { it.isNotBlank() && it == it.trim() }, "blank or padded sql value in $values")
    }

    @Test
    fun `a value no build writes, or null, reads as Unsupported and never throws`() {
        assertEquals(MessageKind.Unsupported, MessageKind.fromSql("future_kind"), "an unlisted value")
        assertEquals(MessageKind.Unsupported, MessageKind.fromSql(null), "a null kind")
        assertEquals(MessageKind.Unsupported, MessageKind.fromSql("Text"), "case differs from the stored value")
    }
}
