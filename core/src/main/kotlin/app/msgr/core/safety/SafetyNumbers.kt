package app.msgr.core.safety

import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.fingerprint.FingerprintParsingException
import org.signal.libsignal.protocol.fingerprint.FingerprintVersionMismatchException
import org.signal.libsignal.protocol.fingerprint.NumericFingerprintGenerator
import org.signal.libsignal.protocol.fingerprint.ScannableFingerprint
import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID

/**
 * One conversation's safety number (MSGR-2.6-ANDROID): the 60 digits both people read out, and the payload the QR
 * code carries. Symmetric: both sides compute the same [digits] whichever of them is "local".
 */
class SafetyNumber internal constructor(
    /** The 60 decimal digits, ungrouped. */
    val digits: String,
    private val scannable: ScannableFingerprint,
) {
    /** [digits] as the 12 groups of 5 the screen shows (3 rows of 4). */
    val groups: List<String> get() = digits.chunked(SafetyNumbers.GROUP_SIZE)

    /** What the QR code encodes: the scannable fingerprint's serialized bytes as Base64 text (safety-number.md). */
    val qrPayload: String get() = Base64.getEncoder().encodeToString(scannable.serialized)

    internal fun compareScanned(scanned: ByteArray): Boolean = scannable.compareTo(scanned)

    /** Never prints the digits: a log line has no use for them. */
    override fun toString(): String = "SafetyNumber(${digits.length} digits)"
}

/** What scanning the other person's QR code said. */
enum class ScanResult {
    /** Their code is the same conversation's fingerprint, computed from both keys this device has on record. */
    Match,

    /** A readable msgr fingerprint for different keys: someone's key is not what the other side sees. */
    Mismatch,

    /** Not a msgr safety-number QR code at all (or a different fingerprint version); shown like a mismatch. */
    Unreadable,
}

/**
 * Safety numbers over libsignal's NumericFingerprintGenerator (iterated SHA-512 over both identity keys and stable
 * identifiers): a thin wrapper so the parameters — [ITERATIONS], [VERSION], the identifier encoding and the QR text
 * encoding — live in one place and match iOS (MSGR-2.7-IOS) byte for byte. No crypto is done here.
 *
 * The stable identifier of an account is its ACI's 16 UUID bytes, big-endian — libsignal's ServiceId.Aci binary
 * form. Contract and pinned vector: docs/safety-number.md.
 */
object SafetyNumbers {
    /** SHA-512 iterations; Signal's value, which iOS uses too. */
    const val ITERATIONS = 5200

    /** The fingerprint version for ACI-based identifiers. */
    const val VERSION = 2

    /** Digits per displayed group. */
    const val GROUP_SIZE = 5

    private const val UUID_BYTES = 16

    /**
     * The safety number between [localAci] (with [localKey]) and [remoteAci] (with [remoteKey]). Throws
     * IllegalArgumentException when an ACI is not a UUID.
     */
    fun compute(
        localAci: String,
        localKey: IdentityKey,
        remoteAci: String,
        remoteKey: IdentityKey,
    ): SafetyNumber {
        val fingerprint =
            NumericFingerprintGenerator(ITERATIONS)
                .createFor(VERSION, stableIdentifier(localAci), localKey, stableIdentifier(remoteAci), remoteKey)
        return SafetyNumber(fingerprint.displayableFingerprint.displayText, fingerprint.scannableFingerprint)
    }

    /**
     * Compares [scannedText] — the other person's QR payload — with [number]. Never throws: text that is not Base64,
     * not a fingerprint, or another version is [ScanResult.Unreadable].
     */
    fun compare(
        number: SafetyNumber,
        scannedText: String,
    ): ScanResult {
        val bytes =
            try {
                Base64.getDecoder().decode(scannedText.trim())
            } catch (_: IllegalArgumentException) {
                return ScanResult.Unreadable
            }
        return try {
            if (number.compareScanned(bytes)) ScanResult.Match else ScanResult.Mismatch
        } catch (_: FingerprintParsingException) {
            ScanResult.Unreadable
        } catch (_: FingerprintVersionMismatchException) {
            ScanResult.Unreadable
        }
    }

    /**
     * Whether [text] has the shape of a safety-number QR payload (MSGR-31.13-ANDROID): Base64 whose bytes start like
     * libsignal's serialized scannable fingerprint — field 1 (version) = [VERSION], `0x08 0x02`. Base64 alone matches
     * far too much ordinary text, so the version prefix is what tells a safety-number code apart. Shape only: nothing
     * is compared, and nothing here says whose number it is.
     */
    fun isScannablePayload(text: String): Boolean {
        val bytes =
            try {
                Base64.getDecoder().decode(text.trim())
            } catch (_: IllegalArgumentException) {
                return false
            }
        return bytes.size > SCANNABLE_PREFIX.size && SCANNABLE_PREFIX.indices.all { bytes[it] == SCANNABLE_PREFIX[it] }
    }

    /** The serialized scannable fingerprint's first two bytes: protobuf field 1, varint, value [VERSION]. */
    private val SCANNABLE_PREFIX = byteArrayOf(0x08, VERSION.toByte())

    /** [aci]'s 16 UUID bytes, most significant first: the stable identifier both platforms hash. */
    fun stableIdentifier(aci: String): ByteArray {
        val uuid = UUID.fromString(aci)
        return ByteBuffer
            .allocate(UUID_BYTES)
            .putLong(uuid.mostSignificantBits)
            .putLong(uuid.leastSignificantBits)
            .array()
    }
}
