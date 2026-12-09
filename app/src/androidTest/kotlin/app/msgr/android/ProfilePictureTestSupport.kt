package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import app.msgr.android.db.MsgrDb
import app.msgr.android.net.MsgrHttp
import app.msgr.android.profile.AvatarBitmaps
import app.msgr.android.profile.EncryptedAvatarStore
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.profile.AvatarCache
import app.msgr.core.profile.AvatarChange
import app.msgr.core.profile.DefaultProfileClient
import app.msgr.core.profile.InMemoryProfileStore
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfilePublisher
import app.msgr.core.profile.ProfileSync
import app.msgr.core.profile.ProfileSyncResult
import app.msgr.core.profile.PublishResult
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.BufferedSink
import org.json.JSONObject
import org.junit.rules.ExternalResource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-2.14-ANDROID: a local relay for the two-client profile-picture flow — a TLS MockWebServer only MsgrHttp's test
 * seam (and [ProfileClientA]'s own client) trusts, serving msgr-server's profile routes in MSGR-2.2-SERVER's shapes
 * (contracts/msgr-2-8-android.yaml): PUT /v1/profile stores the caller's body (caller from the Basic credential), GET
 * /v1/profile/{aci} serves it back with the avatar as an https URL on this server, POST /v1/profile/avatar/upload-url
 * mints a fresh `avatars/<caller>/<22>` key per upload (as the server does, so a changed picture is a new object), and
 * /blobs/ is the object store. Every request is [recorded], so a test can show what each client sent.
 */
class ProfileRelayRule : ExternalResource() {
    private val server = MockWebServer()
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
    val recorded = CopyOnWriteArrayList<RecordedRequest>()

    /** Every request as sent, body included (the dispatcher consumes [recorded]'s bodies), in arrival order. */
    val seen = CopyOnWriteArrayList<SeenRequest>()
    val profiles = ConcurrentHashMap<String, String>()
    val objects = ConcurrentHashMap<String, ByteArray>()

    /**
     * Each account's stored flagsCiphertext (standard base64), MSGR-33.2-SERVER's rule as :core's FakeProfileServer
     * models it: a PUT /v1/profile that carries one replaces it, one that omits it KEEPS it, and GET serves it when
     * set. A test sets, tampers (overwrite) or removes an account's flags straight on this map — the relay-side hook.
     */
    val flags = ConcurrentHashMap<String, String>()

    @Volatile
    private var minted = 0

    /** The profile GETs account [aci]'s profile has been served so far. */
    fun profileGets(aci: String): Int = recorded.count { it.method == "GET" && it.path == "/v1/profile/$aci" }

    /** An HTTP client trusting only this relay, for the second, in-process client. */
    fun client(): OkHttpClient = OkHttpClient
        .Builder()
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .build()

    /** This relay's versioned API base, e.g. https://localhost:port/v1. */
    fun base(): String = server.url("/v1").toString().trimEnd('/')

    override fun before() {
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    recorded += request
                    seen += SeenRequest(request, request.body.clone().readByteArray())
                    return respond(request)
                }
            }
        server.start()
        MsgrHttp.overrideForTest(base(), clientTls.sslSocketFactory(), clientTls.trustManager)
    }

    override fun after() {
        MsgrHttp.resetForTest()
        server.shutdown()
    }

    private fun respond(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val caller = caller(request)
        return when {
            request.method == "PUT" && path == "/v1/profile" && caller != null -> {
                val body = request.body.readUtf8()
                profiles[caller] = body
                JSONObject(body).optString("flagsCiphertext").takeIf { it.isNotEmpty() }?.let { flags[caller] = it }
                MockResponse().setResponseCode(204)
            }
            request.method == "POST" && path == "/v1/profile/avatar/upload-url" && caller != null -> {
                val length = JSONObject(request.body.readUtf8()).getLong("contentLength")
                val key = "avatars/$caller/" + "A".repeat(KEY_PREFIX) + "%02d".format(minted++)
                val upload = server.url("/blobs/$key").toString()
                json("""{"avatarKey":"$key","uploadUrl":"$upload","uploadHeaders":{"content-length":"$length"}}""")
            }
            request.method == "GET" && path.startsWith("/v1/profile/") -> {
                val aci = path.removePrefix("/v1/profile/")
                profiles[aci]?.let { json(served(it, flags[aci])) } ?: notFound()
            }
            request.method == "PUT" && path.startsWith(BLOBS) -> {
                objects[path.removePrefix(BLOBS)] = request.body.readByteArray()
                MockResponse().setResponseCode(200)
            }
            request.method == "GET" && path.startsWith(BLOBS) ->
                objects[path.removePrefix(BLOBS)]?.let { MockResponse().setBody(Buffer().write(it)) } ?: notFound()
            else -> notFound()
        }
    }

    /**
     * What GET /profile/{aci} serves: the stored ciphertexts, the account's stored [flagsCiphertext] when it has one
     * (MSGR-33.6-ANDROID), and, when set, the avatar as a URL on this server.
     */
    private fun served(
        stored: String,
        flagsCiphertext: String?,
    ): String {
        val body = JSONObject(stored)
        val out = JSONObject()
        out.put("nameCiphertext", body.getString("nameCiphertext"))
        out.put("aboutCiphertext", body.getString("aboutCiphertext"))
        out.put("identityKey", "BQ==")
        flagsCiphertext?.let { out.put("flagsCiphertext", it) }
        if (!body.isNull("avatarKey")) out.put("avatarUrl", server.url(BLOBS + body.getString("avatarKey")).toString())
        return out.toString()
    }

    /** The account a Basic `<aci>.<device>:<password>` credential names. */
    private fun caller(request: RecordedRequest): String? {
        val header = request.getHeader("Authorization")?.removePrefix("Basic ") ?: return null
        val decoded = String(Base64.decode(header, Base64.NO_WRAP))
        return decoded.substringBefore(':').substringBefore('.')
    }

    private fun json(body: String) = MockResponse().setResponseCode(200).setBody(body)

    private fun notFound() = MockResponse().setResponseCode(404).setBody("{}")

    private companion object {
        const val BLOBS = "/blobs/"
        const val KEY_PREFIX = 20
    }
}

/** One request [ProfileRelayRule] received: what the client sent, with its body copied before the relay read it. */
class SeenRequest(
    request: RecordedRequest,
    val body: ByteArray,
) {
    val method: String = request.method.orEmpty()
    val path: String = request.path.orEmpty()
    val authorization: String? = request.getHeader("Authorization")
    val contentType: String? = request.getHeader("Content-Type")
    val contentLength: String? = request.getHeader("Content-Length")

    /**
     * A PUT /v1/profile that carries flagsCiphertext (MSGR-33.6-ANDROID): the screenshot-flag publish the app's runtime
     * sends once per build on the primary device, which no profile-picture claim is about.
     */
    val isFlagPublish: Boolean =
        method == "PUT" &&
            path == "/v1/profile" &&
            runCatching { JSONObject(String(body)).has("flagsCiphertext") }.getOrDefault(false)

    override fun toString(): String = "$method $path"
}

/**
 * The OTHER client (account [aci]): :core's own ProfilePublisher, over HTTPS to [relay] with its own Basic credential
 * and object-store PUTs — the same publish path the app runs, in a second identity, so the device under test only ever
 * sees what it fetches from the relay. When the app under test is the one publishing, [fetchAvatarOf] is this client
 * receiving: :core's ProfileSync over the same relay, holding the key the app shared.
 */
class ProfileClientA(
    private val relay: ProfileRelayRule,
    val aci: String,
) {
    private val http = relay.client()
    private val store = InMemoryProfileStore()

    /** The profile key A shares with B in its messages. */
    val profileKey: ProfileKey get() = store.selfProfileKey()

    private val transport =
        object : HttpTransport {
            override fun execute(request: HttpRequest): HttpResponse {
                val body = request.jsonBody?.toRequestBody(JSON)
                val credential = Base64.encodeToString("$aci.1:a-password".toByteArray(), Base64.NO_WRAP)
                val call =
                    Request
                        .Builder()
                        .url(relay.base() + request.path)
                        .method(request.method.name, body)
                        .header("Authorization", "Basic $credential")
                        .build()
                return http.newCall(call).execute().use { HttpResponse(it.code, it.body?.string().orEmpty()) }
            }
        }

    private val blobs =
        object : BlobTransport {
            override fun put(
                url: String,
                headers: Map<String, String>,
                contentLength: Long,
                open: () -> InputStream,
            ): Int {
                val bytes = open().use { it.readBytes() }
                val body =
                    object : RequestBody() {
                        override fun contentType() = null

                        override fun contentLength() = contentLength

                        override fun writeTo(sink: BufferedSink) {
                            sink.write(bytes)
                        }
                    }
                return http.newCall(Request.Builder().url(url).put(body).build()).execute().use { it.code }
            }

            override fun get(
                url: String,
                sink: OutputStream,
            ): Int = http.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (response.isSuccessful) response.body?.byteStream()?.use { it.copyTo(sink) }
                response.code
            }
        }

    /** The pictures A decrypted from other accounts' profiles, by account. */
    private val received = ConcurrentHashMap<String, ByteArray>()

    private val avatars =
        object : AvatarCache {
            override fun put(
                aci: String,
                jpeg: ByteArray,
            ): String {
                received[aci] = jpeg
                return aci
            }

            override fun delete(aci: String) {
                received.remove(aci)
            }

            override fun contains(aci: String): Boolean = received.containsKey(aci)
        }

    /** Publishes A's name and [avatar] change, as Settings → Profile's Save does. */
    fun publish(avatar: AvatarChange): PublishResult {
        val publisher = ProfilePublisher(DefaultProfileClient(transport, aci), blobs, store, aci)
        return publisher.publish(NAME, "", avatar)
    }

    /**
     * A, the primary device, publishes its screenshot flag as ScreenshotFlagSync does (MSGR-33.6-ANDROID): A's last
     * published profile plus flagsCiphertext, so the relay keeps A's flag for whoever fetches A's profile.
     */
    fun publishFlags(allowed: Boolean): PublishResult {
        val publisher = ProfilePublisher(DefaultProfileClient(transport, aci), blobs, store, aci)
        return publisher.publishFlags(allowed)
    }

    /**
     * A fetches [other]'s profile from the relay with the [key] [other] shared, as its own ProfileSync does, and returns
     * the decrypted picture it now holds for [other] (null when none), with what the fetch did.
     */
    fun fetchAvatarOf(
        other: String,
        key: ProfileKey,
    ): Pair<ProfileSyncResult, ByteArray?> {
        store.setContactProfileKey(other, key)
        val sync = ProfileSync(DefaultProfileClient(transport, aci), store, blobs, avatars, System::currentTimeMillis)
        return sync.fetchContact(other) to received[other]
    }

    companion object {
        const val NAME = "Ada Lovelace"
        private val JSON = "application/json".toMediaType()
    }
}

/** A real JPEG of one [color], [size] px square: what AvatarImage would have produced from a picked photo. */
fun solidJpeg(
    color: Int,
    size: Int = 64,
): ByteArray {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).drawColor(color)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
    bitmap.recycle()
    return out.toByteArray()
}

/** Two visibly different avatars. */
val AVATAR_V1: ByteArray by lazy { solidJpeg(Color.RED) }
val AVATAR_V2: ByteArray by lazy { solidJpeg(Color.BLUE) }

/** [aci]'s avatar as the app's EncryptedAvatarStore holds it, decrypted, or null. */
fun storedAvatar(aci: String): ByteArray? = EncryptedAvatarStore(targetContext()).read(aci)

/** Writes [jpeg] as [aci]'s cached avatar through the app's own store. */
fun cacheAvatar(
    aci: String,
    jpeg: ByteArray,
): String = EncryptedAvatarStore(targetContext()).put(aci, jpeg)

/**
 * Waits (bounded) until a node matching [matcher] exists in the UNMERGED tree: an avatar tile sits inside the chat
 * row's clickable, which merges its children's semantics, so the tile's own tag is only addressable unmerged.
 */
fun ComposeTestRule.awaitUnmerged(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) { onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
}

/** The single node tagged [tag], looked up in the unmerged tree (see [awaitUnmerged]). */
fun ComposeTestRule.tagged(tag: String): SemanticsNodeInteraction = onNode(hasTestTag(tag), useUnmergedTree = true)

/** Starts and ends each test with no cached avatar file and a cold decoded-avatar cache. */
class FreshAvatarsRule : ExternalResource() {
    override fun before() = reset()

    override fun after() = reset()

    private fun reset() {
        File(targetContext().filesDir, "avatars").deleteRecursively()
        AvatarBitmaps.cache.evictAll()
    }
}

/** Runs [block] on msgr.db's single-writer dispatcher; the database is opened first, outside it. */
fun <T> onMsgrDb(block: (MsgrDb) -> T): T {
    val db = runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()) } }
    return runBlocking { withContext(MsgrDb.dispatcher) { block(db) } }
}

private const val JPEG_QUALITY = 90
