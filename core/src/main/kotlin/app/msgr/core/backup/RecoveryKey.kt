package app.msgr.core.backup

import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.kdf.HKDF
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Random

/**
 * The secure-backup recovery key (MSGR-9.2-ANDROID), the byte contract MSGR-9.1-SERVER and MSGR-9.3-IOS share
 * (docs/content-schema.md, "Secure backups"): 40 random bytes written as 64 characters, 5 bits per character most
 * significant first, over [ALPHABET] (no l, o, 0 or 1, so nothing reads as something else), displayed in 16 groups of
 * 4. Input is case-insensitive and ignores spaces. It is made on the phone, shown once, and never leaves it except in
 * the user's own hands — the key material is what [derive] turns into everything a backup needs.
 *
 * Holds the bytes, so [toString] says nothing about them. Pure JVM so the contract vector is a unit test.
 */
class RecoveryKey private constructor(
    private val material: ByteArray,
) {
    /** The 64 characters, lowercase, no spaces. */
    val text: String = encode(material)

    /** [text] as the 16 groups of 4 the screen shows. */
    val groups: List<String> get() = text.chunked(GROUP_CHARS)

    /** [groups] joined by single spaces: the form the key is copied, shared and printed in. */
    val display: String get() = groups.joinToString(" ")

    /** A copy of the 40 key bytes. */
    fun bytes(): ByteArray = material.copyOf()

    /** The keys this recovery key opens: backupId, the auth key pair and archiveKey ([BackupKeys]). */
    fun derive(): BackupKeys = BackupKeys.derive(material)

    override fun equals(other: Any?): Boolean = other is RecoveryKey && MessageDigest.isEqual(material, other.material)

    override fun hashCode(): Int = material.contentHashCode()

    /** Never the key: a recovery key opens a whole message history. */
    override fun toString(): String = "RecoveryKey(redacted)"

    /** The contract's alphabet and sizes, and the ways a key comes to exist. */
    companion object {
        /** 32 characters, 5 bits each; index = value. */
        const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

        /** Key material: 40 bytes (320 bits). */
        const val KEY_BYTES = 40

        /** Characters in a key: 64 (320 bits / 5). */
        const val KEY_CHARS = 64

        /** Characters per displayed group. */
        const val GROUP_CHARS = 4

        private const val BITS_PER_CHAR = 5
        private const val BITS_PER_BYTE = 8
        private const val CHAR_MASK = 0x1F
        private const val BYTE_MASK = 0xFF

        /** A fresh key from [random] (SecureRandom; a test injects a seeded one). */
        fun generate(random: Random = SecureRandom()): RecoveryKey {
            val material = ByteArray(KEY_BYTES)
            random.nextBytes(material)
            return RecoveryKey(material)
        }

        /** The key whose material is exactly [bytes] (40 of them). */
        fun fromBytes(bytes: ByteArray): RecoveryKey {
            require(bytes.size == KEY_BYTES) { "a recovery key is $KEY_BYTES bytes, was ${bytes.size}" }
            return RecoveryKey(bytes.copyOf())
        }

        /**
         * The key [input] spells — any case, spaces anywhere — or null when what is left is not exactly 64 characters
         * of [ALPHABET].
         */
        fun parse(input: String): RecoveryKey? {
            val chars = normalize(input)
            if (chars.length != KEY_CHARS || !chars.all(::isKeyChar)) return null
            return RecoveryKey(decode(chars))
        }

        /** [input] lowercased with every space removed: what [parse] reads, and what the key field keeps. */
        fun normalize(input: String): String = input.filterNot(Char::isWhitespace).lowercase()

        /** True when [c] (either case) is one of [ALPHABET]'s characters. */
        fun isKeyChar(c: Char): Boolean = c.lowercaseChar() in ALPHABET

        private fun encode(bytes: ByteArray): String {
            val out = StringBuilder(KEY_CHARS)
            var buffer = 0
            var bits = 0
            bytes.forEach { byte ->
                buffer = (buffer shl BITS_PER_BYTE) or (byte.toInt() and BYTE_MASK)
                bits += BITS_PER_BYTE
                while (bits >= BITS_PER_CHAR) {
                    bits -= BITS_PER_CHAR
                    out.append(ALPHABET[(buffer shr bits) and CHAR_MASK])
                }
            }
            return out.toString()
        }

        private fun decode(chars: String): ByteArray {
            val out = ByteArray(KEY_BYTES)
            var buffer = 0
            var bits = 0
            var index = 0
            chars.forEach { c ->
                buffer = (buffer shl BITS_PER_CHAR) or ALPHABET.indexOf(c)
                bits += BITS_PER_CHAR
                if (bits >= BITS_PER_BYTE) {
                    bits -= BITS_PER_BYTE
                    out[index++] = ((buffer shr bits) and BYTE_MASK).toByte()
                }
            }
            return out
        }
    }
}

/**
 * What a [RecoveryKey] derives (MSGR-9.2-ANDROID; the contract in docs/content-schema.md): HKDF-SHA256 with an empty
 * salt over the 40 key bytes — libsignal's HKDF, never a hand-rolled one —
 *
 * - [backupId]: 16 bytes, info `msgr-backup-id` — the backup's name on the server (X-Backup-Id);
 * - the auth private key: 32 bytes, info `msgr-backup-auth`, used as a libsignal private key (XEdDSA signatures over
 *   every backup request, [sign]); [authPublicKey] is its 33-byte serialization, 0x05 then the X25519 key;
 * - [archiveKey]: 32 bytes, info `msgr-backup-archive` — the chunked-AEAD key the archive is sealed under;
 * - [mediaKey]: per attachment, HKDF-SHA256 over [archiveKey] with info `msgr-backup-media:<attachmentId>`.
 *
 * libsignal 0.86 has no Curve.decodePrivatePoint; `ECPrivateKey(bytes)` is the same deserialization. Holds secrets, so
 * [toString] is redacted.
 */
class BackupKeys private constructor(
    private val id: ByteArray,
    private val authPrivate: ByteArray,
    private val archive: ByteArray,
) {
    private val privateKey: ECPrivateKey by lazy { ECPrivateKey(authPrivate) }

    /** A copy of the 16-byte backupId. */
    val backupId: ByteArray get() = id.copyOf()

    /** A copy of the 32-byte archiveKey. */
    val archiveKey: ByteArray get() = archive.copyOf()

    /** The serialized auth public key (33 bytes: 0x05 then the X25519 key), as PUT /backups/auth registers it. */
    val authPublicKey: ByteArray by lazy { privateKey.getPublicKey().serialize() }

    /** The XEdDSA signature (64 bytes) of [message] under the auth private key. */
    fun sign(message: ByteArray): ByteArray = privateKey.calculateSignature(message)

    /** Attachment [attachmentId]'s 32-byte media key: what the paid tier re-encrypts that attachment under. */
    fun mediaKey(attachmentId: String): ByteArray = hkdf(archive, MEDIA_INFO_PREFIX + attachmentId, KEY_BYTES)

    override fun toString(): String = "BackupKeys(redacted)"

    /** The contract's HKDF info strings and output sizes. */
    companion object {
        /** backupId's HKDF info. */
        const val ID_INFO = "msgr-backup-id"

        /** The auth private key's HKDF info. */
        const val AUTH_INFO = "msgr-backup-auth"

        /** archiveKey's HKDF info. */
        const val ARCHIVE_INFO = "msgr-backup-archive"

        /** A media key's HKDF info, before the attachment id. */
        const val MEDIA_INFO_PREFIX = "msgr-backup-media:"

        /** backupId's length. */
        const val ID_BYTES = 16

        /** The auth private key's, archiveKey's and a media key's length. */
        const val KEY_BYTES = 32

        internal fun derive(material: ByteArray): BackupKeys = BackupKeys(
            id = hkdf(material, ID_INFO, ID_BYTES),
            authPrivate = hkdf(material, AUTH_INFO, KEY_BYTES),
            archive = hkdf(material, ARCHIVE_INFO, KEY_BYTES),
        )

        /** HKDF-SHA256 with an empty salt (libsignal's three-argument form: no salt = a zero-length one). */
        private fun hkdf(
            material: ByteArray,
            info: String,
            length: Int,
        ): ByteArray = HKDF.deriveSecrets(material, info.toByteArray(Charsets.UTF_8), length)
    }
}
