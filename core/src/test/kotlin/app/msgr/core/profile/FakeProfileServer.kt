package app.msgr.core.profile

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.InputStream
import java.io.OutputStream

/**
 * msgr-server's profile routes in memory (MSGR-2.2-SERVER's shapes): PUT /profile stores the caller's body verbatim,
 * GET /profile/{aci} serves it back with a presigned avatar URL, upload-url mints `avatars/<caller>/<22>`, and the
 * object store keeps what is PUT. Every request is recorded with its caller, so tests read the exact wire.
 */
class FakeProfileServer {
    /** One recorded request and who sent it. */
    data class Call(
        val callerAci: String,
        val request: HttpRequest,
    )

    val calls = mutableListOf<Call>()
    val profiles = mutableMapOf<String, String>()
    val objects = mutableMapOf<String, ByteArray>()

    /**
     * Each account's stored flagsCiphertext (standard base64), MSGR-33.2-SERVER's rule: a PUT that carries one replaces
     * it and a PUT that omits it KEEPS it, so a name publish never drops the screenshot flag. GET serves it when set.
     */
    val flags = mutableMapOf<String, String>()

    /** When set, every GET /profile/{aci} answers this status with an empty body (a relay outage). */
    var getStatus: Int? = null

    /** Every object-store GET, by its URL (signature included). */
    val blobGets = mutableListOf<String>()
    private var minted = 0
    private var signed = 0

    /** The msgr API as account [callerAci] sees it. */
    fun transport(callerAci: String): HttpTransport = object : HttpTransport {
        override fun execute(request: HttpRequest): HttpResponse {
            calls += Call(callerAci, request)
            return handle(callerAci, request)
        }
    }

    /** The object store (presigned URLs, no credential). */
    fun blobs(): BlobTransport = object : BlobTransport {
        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int {
            val body = open().use { it.readBytes() }
            if (body.size.toLong() != contentLength || headers["content-length"] != contentLength.toString()) return 403
            objects[url.removePrefix(BLOB_BASE)] = body
            return 200
        }

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int {
            blobGets += url
            val body = objects[url.removePrefix(BLOB_BASE).substringBefore('?')] ?: return 404
            sink.write(body)
            return 200
        }
    }

    private fun handle(
        caller: String,
        request: HttpRequest,
    ): HttpResponse = when {
        request.method == HttpMethod.PUT && request.path == "/profile" -> {
            val body = checkNotNull(request.jsonBody)
            profiles[caller] = body
            ((Json.parseToJsonElement(body) as JsonObject)["flagsCiphertext"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.let { flags[caller] = it.content }
            HttpResponse(204, "")
        }
        request.method == HttpMethod.GET && request.path.startsWith("/profile/") -> {
            val aci = request.path.removePrefix("/profile/")
            val status = getStatus
            val body = profiles[aci]
            when {
                status != null -> HttpResponse(status, "{}")
                body != null -> HttpResponse(200, served(body, flags[aci]))
                else -> HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
            }
        }
        request.method == HttpMethod.POST && request.path == "/profile/avatar/upload-url" -> {
            val length = Json.parseToJsonElement(checkNotNull(request.jsonBody)) as JsonObject
            val key = "avatars/$caller/" + "A".repeat(21) + ('a' + minted++)
            val contentLength = length["contentLength"]!!.jsonPrimitive.long
            HttpResponse(
                200,
                """{"avatarKey":"$key","uploadUrl":"$BLOB_BASE$key",""" +
                    """"uploadHeaders":{"content-length":"$contentLength"}}""",
            )
        }
        else -> HttpResponse(404, "{}")
    }

    /**
     * What GET serves for a stored PUT body: the ciphertexts, an identity key, and the avatar as a presigned URL —
     * signed anew on every GET, like the real server's, so only the object path identifies the picture.
     * [flagsCiphertext] is the account's stored flags, left out when it has none.
     */
    private fun served(
        stored: String,
        flagsCiphertext: String?,
    ): String {
        val body = Json.parseToJsonElement(stored) as JsonObject
        return buildJsonObject {
            put("nameCiphertext", body.getValue("nameCiphertext"))
            put("aboutCiphertext", body.getValue("aboutCiphertext"))
            put("identityKey", "BQ==")
            flagsCiphertext?.let { put("flagsCiphertext", it) }
            body["avatarKey"]?.jsonPrimitive?.content?.let { put("avatarUrl", "$BLOB_BASE$it?X-Signature=${signed++}") }
        }.toString()
    }

    /** The object store's URL base. */
    companion object {
        const val BLOB_BASE = "https://objects.test/"
    }
}
