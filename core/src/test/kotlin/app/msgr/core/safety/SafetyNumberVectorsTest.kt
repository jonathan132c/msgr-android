package app.msgr.core.safety

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKey
import java.io.File

/**
 * docs/safety-number.md is the contract iOS (MSGR-2.7-IOS) reproduces (MSGR-2.6-ANDROID). This reads THAT file — its
 * path is passed by core/build.gradle.kts — so the doc and [SafetyNumbers] cannot drift apart: every vector must
 * compute to its digits and QR payload, both directions must agree, and each side's code must match the other.
 */
class SafetyNumberVectorsTest {
    private class Vector(
        val name: String,
        val fields: Map<String, String>,
    ) {
        fun field(key: String): String = checkNotNull(fields[key]) { "vector $name has no $key" }

        fun compute(): SafetyNumber = SafetyNumbers.compute(
            field("localAci"),
            IdentityKey(hex(field("localIdentityKey"))),
            field("remoteAci"),
            IdentityKey(hex(field("remoteIdentityKey"))),
        )
    }

    private val vectors: List<Vector> by lazy {
        val path = checkNotNull(System.getProperty("msgr.safetyNumber")) { "msgr.safetyNumber is not set" }
        FENCE.findAll(File(path).readText(Charsets.UTF_8)).map { match ->
            val fields =
                match.groupValues[2].lines().filter { it.isNotBlank() }.associate {
                    val parts = it.split('=', limit = 2)
                    parts[0].trim() to parts.getOrElse(1) { "" }.trim()
                }
            Vector(match.groupValues[1], fields)
        }.toList()
    }

    @Test
    fun `the doc holds both directions of one pair`() {
        assertEquals(listOf("alice-to-bob", "bob-to-alice"), vectors.map { it.name }, "vectors in the doc")
    }

    @Test
    fun `every vector computes to its documented digits and QR payload`() {
        vectors.forEach { vector ->
            val number = vector.compute()
            assertEquals(vector.field("digits"), number.digits, "${vector.name} computes ${number.digits}")
            assertEquals(vector.field("qrPayload"), number.qrPayload, "${vector.name} QR ${number.qrPayload}")
        }
    }

    @Test
    fun `both directions show the same digits and accept each other's code`() {
        val (ab, ba) = vectors.map { it.compute() }

        assertEquals(ab.digits, ba.digits, "the two sides disagree")
        assertEquals(ScanResult.Match, SafetyNumbers.compare(ab, ba.qrPayload), "alice scans bob's documented code")
        assertEquals(ScanResult.Match, SafetyNumbers.compare(ba, ab.qrPayload), "bob scans alice's documented code")
    }

    private companion object {
        val FENCE = Regex("```text vector=([^\\s]+)\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)

        fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
