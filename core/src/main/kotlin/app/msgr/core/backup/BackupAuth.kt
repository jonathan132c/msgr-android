package app.msgr.core.backup

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import java.security.MessageDigest
import java.util.Base64

/**
 * The ONE place backup requests are signed (MSGR-9.2-ANDROID over MSGR-9.1-SERVER's src/backups/signature.ts). A
 * backup belongs to a recovery key, not an account, so no device credential is ever attached (every request it builds
 * is `authenticated = false`); instead every request after PUT /backups/auth carries
 *
 * - `X-Backup-Id`: standard padded base64 of the 16-byte backupId;
 * - `X-Backup-Timestamp`: [clock] in epoch milliseconds (the server refuses one more than 5 minutes off);
 * - `X-Backup-Signature`: base64 of the libsignal XEdDSA signature over UTF-8
 *   `<METHOD>\n<path and query>\n<timestamp>\n<lowercase hex SHA-256 of the body>` ([canonical]).
 *
 * The signed path is the one the server sees, `/v1` included (the server signs `request.raw.url`, and the MSGR-9.1
 * contract vector signs `GET /v1/backups/info`): [HttpRequest.path] is relative to `<MSGR_BASE_URL>/v1`, so the
 * signature covers [API_PREFIX] + path. The body hashed is the exact UTF-8 the transport sends; no body hashes as
 * empty.
 */
class BackupAuth(
    private val keys: BackupKeys,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The base64 backupId: X-Backup-Id. */
    val backupIdHeader: String = b64(keys.backupId)

    /** The signed request [method] [path] with [jsonBody]: the three backup headers, no device credential. */
    fun signed(
        method: HttpMethod,
        path: String,
        jsonBody: String? = null,
    ): HttpRequest = HttpRequest(
        method = method,
        path = path,
        jsonBody = jsonBody,
        authenticated = false,
        headers = headers(method, path, jsonBody),
    )

    /** The signature headers for [method] [path] with [jsonBody], at [clock]'s now. */
    fun headers(
        method: HttpMethod,
        path: String,
        jsonBody: String?,
    ): Map<String, String> {
        val timestamp = clock().toString()
        val message = canonical(method, API_PREFIX + path, timestamp, jsonBody.orEmpty().toByteArray(Charsets.UTF_8))
        return linkedMapOf(
            ID_HEADER to backupIdHeader,
            TIMESTAMP_HEADER to timestamp,
            SIGNATURE_HEADER to b64(keys.sign(message)),
        )
    }

    /**
     * PUT /backups/auth: the one unsigned backup route, registering [BackupKeys.authPublicKey] (base64) under
     * X-Backup-Id. Idempotent for the same key; 409 means the id is registered under another.
     */
    fun registration(): HttpRequest {
        val body = """{"publicKey":"${b64(keys.authPublicKey)}"}"""
        return HttpRequest(
            HttpMethod.PUT,
            AUTH_PATH,
            body,
            authenticated = false,
            headers = mapOf(ID_HEADER to backupIdHeader),
        )
    }

    /** Header names, the signed prefix and the canonical string. */
    companion object {
        /** The base64 backupId header. */
        const val ID_HEADER = "X-Backup-Id"

        /** The epoch-milliseconds timestamp header. */
        const val TIMESTAMP_HEADER = "X-Backup-Timestamp"

        /** The base64 XEdDSA signature header. */
        const val SIGNATURE_HEADER = "X-Backup-Signature"

        /** What the transport prepends to every path, and therefore what the server sees and verifies. */
        const val API_PREFIX = "/v1"

        /** PUT /backups/auth, relative to the versioned base. */
        const val AUTH_PATH = "/backups/auth"

        private const val HEX_MASK = 0xFF
        private const val HEX_DIGITS = 2
        private const val HEX_RADIX = 16

        /** The exact bytes signed: UTF-8 `<METHOD>\n<pathAndQuery>\n<timestamp>\n<hex sha256(body)>`. */
        fun canonical(
            method: HttpMethod,
            pathAndQuery: String,
            timestamp: String,
            body: ByteArray,
        ): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { byte ->
                (byte.toInt() and HEX_MASK).toString(HEX_RADIX).padStart(HEX_DIGITS, '0')
            }
            return "${method.name}\n$pathAndQuery\n$timestamp\n$hash".toByteArray(Charsets.UTF_8)
        }

        private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    }
}
