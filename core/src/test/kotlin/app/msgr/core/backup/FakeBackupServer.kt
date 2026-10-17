package app.msgr.core.backup

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.messaging.MessageStore
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.signal.libsignal.protocol.ecc.ECPublicKey
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

/**
 * msgr-server's /v1/backups routes in memory (MSGR-9.1-SERVER's src/backups/routes.ts), with its object store: the
 * backup client's unit tests run against it. It VERIFIES every signed request with libsignal over the canonical
 * string, as the server does (401 on a bad signature, 404 for a backupId with no backup), and records every msgr API
 * request and every object-store call in order.
 */
// detekt ReturnCount / CyclomaticComplexMethod: a fake server is a route table; each early return is one status.
@Suppress("ReturnCount", "CyclomaticComplexMethod")
class FakeBackupServer(
    private val now: () -> Long,
) : HttpTransport,
    BlobTransport {
    /** One msgr API request as sent: method, path, body and headers. */
    data class Call(
        val method: HttpMethod,
        val path: String,
        val body: String?,
        val headers: Map<String, String>,
    )

    private val publicKeys = HashMap<String, ByteArray>()
    private val tiers = HashMap<String, String>()
    private val archives = HashMap<String, ByteArray>()

    /** Every msgr API request, in order. */
    val calls = mutableListOf<Call>()

    /** Every object-store call ("PUT <url>" / "GET <url>"), in order. */
    val blobCalls = mutableListOf<String>()

    /** The stored objects by URL. */
    val objects = HashMap<String, ByteArray>()

    /** When set, GET /backups/info answers this status instead of its usual reply. */
    var infoStatus: Int? = null

    /** When set, every object-store PUT reads part of its body and then throws this (MSGR-11.28: upload failure). */
    var putFailure: Exception? = null

    /** When set, every object-store GET writes part of the object and then throws this (download failure). */
    var getFailure: Exception? = null

    /** When set, every object-store GET answers this status, writing nothing. */
    var getStatus: Int? = null

    /** The msgr API calls to [path], in order. */
    fun callsTo(path: String): List<Call> = calls.filter { it.path == path }

    /** A copy of the archive object stored for [keys], or null. */
    fun archiveOf(keys: BackupKeys): ByteArray? = archives[b64(keys.backupId)]?.copyOf()

    /** Replaces the archive object stored for [keys] with [bytes], as a corrupted or foreign upload would. */
    fun replaceArchive(
        keys: BackupKeys,
        bytes: ByteArray,
    ) {
        val id = b64(keys.backupId)
        check(id in archives) { "no archive stored to replace" }
        archives[id] = bytes
        objects["$OBJECTS/archive/$id"] = bytes
    }

    override fun execute(request: HttpRequest): HttpResponse {
        calls += Call(request.method, request.path, request.jsonBody, request.headers)
        check(!request.authenticated) { "a backup request asked for the device credential" }
        if (request.path == "/backups/auth") return register(request)
        val id = request.headers["X-Backup-Id"] ?: return HttpResponse(UNAUTHORIZED, "")
        val publicKey = publicKeys[id] ?: return HttpResponse(NOT_FOUND, "")
        if (!verifies(request, publicKey)) return HttpResponse(UNAUTHORIZED, "")
        return route(id, request)
    }

    private fun register(request: HttpRequest): HttpResponse {
        val id = request.headers["X-Backup-Id"] ?: return HttpResponse(BAD_REQUEST, "")
        val key = Base64.getDecoder().decode(text(request.jsonBody, "publicKey"))
        val existing = publicKeys[id]
        if (existing != null && !existing.contentEquals(key)) return HttpResponse(CONFLICT, "")
        publicKeys[id] = key
        tiers.putIfAbsent(id, "free")
        return HttpResponse(NO_CONTENT, "")
    }

    private fun verifies(
        request: HttpRequest,
        publicKey: ByteArray,
    ): Boolean {
        val timestamp = request.headers["X-Backup-Timestamp"]?.toLongOrNull() ?: return false
        if (kotlin.math.abs(now() - timestamp) > SKEW_MS) return false
        val signature = Base64.getDecoder().decode(request.headers["X-Backup-Signature"] ?: return false)
        val message =
            BackupAuth.canonical(
                request.method,
                "/v1" + request.path,
                timestamp.toString(),
                request.jsonBody.orEmpty().toByteArray(Charsets.UTF_8),
            )
        return ECPublicKey(publicKey).verifySignature(message, signature)
    }

    private fun route(
        id: String,
        request: HttpRequest,
    ): HttpResponse = when {
        request.method == HttpMethod.POST && request.path == "/backups/upload-url" -> {
            val length = number(request.jsonBody, "contentLength")
            val cap = if (tiers[id] == "paid") PAID_CAP else BackupClient.FREE_ARCHIVE_MAX_BYTES
            if (length > cap) HttpResponse(TOO_LARGE, "") else uploadSlot("$OBJECTS/archive/$id", length)
        }
        request.method == HttpMethod.POST && request.path == "/backups/media/upload-url" -> {
            val mediaId = text(request.jsonBody, "mediaId")
            if (tiers[id] != "paid") {
                HttpResponse(FORBIDDEN, "")
            } else {
                uploadSlot("$OBJECTS/media/$id/$mediaId", number(request.jsonBody, "contentLength"))
            }
        }
        request.method == HttpMethod.GET && request.path.startsWith("/backups/media/") -> {
            val mediaId = request.path.removePrefix("/backups/media/").removeSuffix("/download-url")
            val url = "$OBJECTS/media/$id/$mediaId"
            if (url in objects) HttpResponse(OK, """{"downloadUrl":"$url"}""") else HttpResponse(NOT_FOUND, "")
        }
        request.method == HttpMethod.GET && request.path == "/backups/info" -> info(id)
        request.method == HttpMethod.PUT && request.path == "/backups/tier" -> {
            val tier = if (request.jsonBody.orEmpty().contains("\"paid\"")) "paid" else "free"
            tiers[id] = tier
            HttpResponse(OK, """{"tier":"$tier"}""")
        }
        request.method == HttpMethod.DELETE && request.path == "/backups" -> {
            publicKeys.remove(id)
            archives.remove(id)
            objects.keys.removeAll { it.contains("/$id") }
            HttpResponse(NO_CONTENT, "")
        }
        else -> HttpResponse(NOT_FOUND, "")
    }

    private fun info(id: String): HttpResponse {
        infoStatus?.let { return HttpResponse(it, "") }
        val url = "$OBJECTS/archive/$id"
        val archive = objects[url]
        val archiveFields =
            if (archive == null) "" else ""","archiveBytes":${archive.size},"archiveDownloadUrl":"$url""""
        val body =
            """{"tier":"${tiers[id]}","createdAt":"$STAMP","lastUsedAt":"$STAMP"""" +
                """$archiveFields,"mediaCount":0,"mediaBytes":0}"""
        return HttpResponse(OK, body)
    }

    private fun uploadSlot(
        url: String,
        length: Long,
    ): HttpResponse = HttpResponse(OK, """{"uploadUrl":"$url","uploadHeaders":{"content-length":"$length"}}""")

    private fun number(
        body: String?,
        name: String,
    ): Long {
        val match = checkNotNull(Regex("\"$name\":(\\d+)").find(body.orEmpty())) { "no $name in the body" }
        return match.groupValues[1].toLong()
    }

    private fun text(
        body: String?,
        name: String,
    ): String {
        val match = checkNotNull(Regex("\"$name\":\"([^\"]+)\"").find(body.orEmpty())) { "no $name in the body" }
        return match.groupValues[1]
    }

    override fun put(
        url: String,
        headers: Map<String, String>,
        contentLength: Long,
        open: () -> InputStream,
    ): Int {
        blobCalls += "PUT $url"
        putFailure?.let { failure ->
            open().use { it.read(ByteArray(PARTIAL)) }
            throw failure
        }
        val bytes = open().use { it.readBytes() }
        check(bytes.size.toLong() == contentLength) { "PUT of ${bytes.size} bytes declared $contentLength" }
        objects[url] = bytes
        if (url.startsWith("$OBJECTS/archive/")) archives[url.removePrefix("$OBJECTS/archive/")] = bytes
        return OK
    }

    override fun get(
        url: String,
        sink: OutputStream,
    ): Int {
        blobCalls += "GET $url"
        getStatus?.let { return it }
        val bytes = objects[url] ?: return NOT_FOUND
        getFailure?.let { failure ->
            sink.write(bytes, 0, minOf(PARTIAL, bytes.size))
            throw failure
        }
        sink.write(bytes)
        return OK
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /** Store access that runs inline, as a test needs it. */
    class Inline(
        private val store: MessageStore,
    ) : BackupStoreAccess {
        override fun <T> withStore(block: (MessageStore) -> T): T = block(store)
    }

    /** A media source over in-memory plaintexts keyed by (messageId, index). */
    class Media(
        private val bytes: Map<Pair<String, Int>, ByteArray>,
    ) : BackupMediaSource {
        override fun open(
            messageId: String,
            index: Int,
        ): InputStream? = bytes[messageId to index]?.inputStream()
    }

    private companion object {
        const val OBJECTS = "https://objects.test"
        const val STAMP = "2026-10-14T00:00:00.000Z"
        const val OK = 200
        const val NO_CONTENT = 204
        const val BAD_REQUEST = 400
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        const val CONFLICT = 409
        const val TOO_LARGE = 413
        const val SKEW_MS = 300_000L
        const val PAID_CAP = 5_368_709_120L
        const val PARTIAL = 64
    }
}
