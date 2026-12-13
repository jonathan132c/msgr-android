package app.msgr.android

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.keys.PreKeySync
import app.msgr.android.share.PendingShare
import app.msgr.android.share.ShareShortcuts
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-28.3-ANDROID: the relay one share-sheet send goes through — [MailboxServer] plus [peer]'s key bundle, PUT
 * /v1/messages/{peer} (each body kept for the peer to decrypt), and the attachment store (upload-url minting a
 * presigned url on the same TLS server, the blob PUT kept in [blobs]). Every request body beyond the mailbox's own
 * routes is also kept raw in [bodies], so a test can scan exactly what the app put on the wire for plaintext.
 */
class ShareRelay(
    val peer: Peer,
) {
    /** The rule to chain: the TLS relay itself, routing to this relay's handlers. */
    val mailbox = MailboxServer(::route)

    /** Every PUT /v1/messages/{peer} body, in arrival order. */
    val submitted = CopyOnWriteArrayList<String>()

    /** The object store: blob id to the ciphertext PUT there. */
    val blobs = ConcurrentHashMap<String, ByteArray>()

    /** "METHOD path" and the raw body of every request routed here. */
    val bodies = CopyOnWriteArrayList<Pair<String, ByteArray>>()

    /** MSGR-31.21-ANDROID: while true POST /v1/attachments/upload-url answers 500 (the send's failure boundary). */
    @Volatile
    var failUploadUrl = false

    /**
     * MSGR-31.21-ANDROID: while true a PUT /v1/messages/{peer} answers 500 and is not kept in [submitted] (still in
     * [bodies]), so the outbox keeps the row Sending and tries again on its schedule. Refusing instead of holding the
     * request leaves no send blocked mid-flight.
     */
    @Volatile
    var failMessagePut = false

    private val opened = CopyOnWriteArrayList<Content>()
    private var openedBodies = 0

    /**
     * What the peer decrypted so far from the app's PUTs, opening each new body once in order (a ratchet message
     * decrypts only once).
     */
    @Synchronized
    fun opened(): List<Content> {
        while (openedBodies < submitted.size) opened += peer.open(submitted[openedBodies++])
        return opened.toList()
    }

    /** Requests routed here whose raw body holds [probe] anywhere. */
    fun carrying(probe: ByteArray): List<String> {
        val needle = probe.toByteString()
        return bodies.filter { (_, body) -> body.toByteString().indexOf(needle) >= 0 }.map { it.first }
    }

    private fun route(request: RecordedRequest): MockResponse? {
        val method = request.method
        val path = request.path.orEmpty()
        bodies += "$method $path" to request.body.clone().readByteArray()
        return when {
            method == "GET" && path.startsWith("/v1/keys/${peer.aci}/") -> json(peer.keysJson())
            method == "PUT" && path == "/v1/messages/${peer.aci}" && failMessagePut ->
                MockResponse().setResponseCode(500)
            method == "PUT" && path == "/v1/messages/${peer.aci}" -> {
                submitted += request.body.clone().readUtf8()
                json("{}")
            }
            method == "POST" && path == "/v1/attachments/upload-url" && failUploadUrl ->
                MockResponse().setResponseCode(500)
            method == "POST" && path == "/v1/attachments/upload-url" -> {
                val id = UUID.randomUUID().toString()
                val length = JSONObject(request.body.clone().readUtf8()).getLong("contentLength")
                json(
                    """{"attachmentId":"$id","uploadUrl":"${mailbox.url("$BLOBS$id")}",""" +
                        """"uploadHeaders":{"content-length":"$length"}}""",
                )
            }
            method == "PUT" && path.startsWith(BLOBS) -> {
                blobs[path.removePrefix(BLOBS)] = request.body.clone().readByteArray()
                MockResponse().setResponseCode(200)
            }
            method == "GET" && path.startsWith(BLOBS) ->
                blobs[path.removePrefix(BLOBS)]?.let { MockResponse().setBody(Buffer().write(it)) }
            else -> null
        }
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val BLOBS = "/blobs/"
    }
}

/**
 * An implicit share intent as another app's share sheet sends it, resolved through the PRODUCTION manifest: the
 * package manager must pick MainActivity for it (the assertion fails otherwise), and the returned intent is that
 * resolution made explicit so ActivityScenario can launch it.
 */
fun resolvedShareIntent(build: Intent.() -> Unit): Intent {
    val context = targetContext()
    val intent = Intent(Intent.ACTION_SEND).apply(build).setPackage(context.packageName)
    val resolved = context.packageManager.resolveActivity(intent, 0)?.activityInfo
    assertEquals("share resolution", MainActivity::class.java.name, resolved?.name)
    return intent.setClassName(context.packageName, checkNotNull(resolved).name)
}

/** Shared text, resolved like [resolvedShareIntent]. */
fun shareTextIntent(text: String): Intent = resolvedShareIntent {
    type = "text/plain"
    putExtra(Intent.EXTRA_TEXT, text)
}

/** One shared photo by its content [uri], with the read grant a gallery attaches. */
fun shareImageIntent(uri: Uri): Intent = resolvedShareIntent {
    type = "image/jpeg"
    putExtra(Intent.EXTRA_STREAM, uri)
    clipData = ClipData.newRawUri(null, uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/**
 * MSGR-28.2-ANDROID: the intent the system sends when a direct-share target is tapped — the share (text, or a photo
 * with its read grant) plus the shortcut's id, aimed at res/xml/shortcuts.xml's target class — resolved like
 * [resolvedShareIntent] through the production manifest.
 */
fun directShareIntent(
    conversationId: String,
    text: String? = null,
    image: Uri? = null,
): Intent = resolvedShareIntent {
    if (image != null) {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, image)
        clipData = ClipData.newRawUri(null, image)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } else {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, checkNotNull(text) { "a direct share carries text or a photo" })
    }
    putExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID, conversationId)
}

/**
 * MSGR-28.2-ANDROID: starts and ends each test with no publisher loop, no published shortcut and the shortcut
 * service's background rate limit reset (an instrumentation process is a background app to it), so each test's
 * [ShareShortcuts.start] follows this test's msgr.db and its publishes are never throttled by an earlier run.
 */
class FreshShareShortcutsRule : ExternalResource() {
    override fun before() = reset()

    override fun after() = reset()

    private fun reset() {
        ShareShortcuts.stopForTest()
        ShortcutManagerCompat.removeAllDynamicShortcuts(targetContext())
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        // Reading the output to its end is the signal the shell command finished.
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("cmd shortcut reset-throttling"))
            .use { it.readBytes() }
    }
}

/** Waits, bounded, until the publisher reports a publish of exactly [ids] (its own signal, never a sleep). */
fun awaitPublishedShortcuts(ids: List<String>) {
    val seen = runBlocking {
        withTimeoutOrNull(PUBLISH_TIMEOUT_MS) { ShareShortcuts.published.first { it == ids } }
    }
    assertEquals("published share shortcuts within $PUBLISH_TIMEOUT_MS ms", ids, seen ?: ShareShortcuts.published.value)
}

/** The bound of [awaitPublishedShortcuts]: a msgr.db open plus the publisher's debounce. */
const val PUBLISH_TIMEOUT_MS = 20_000L

/**
 * A photo in the device's shared gallery (MediaStore, outside every app-private directory), as a gallery app
 * shares it: [bytes] are written once, the content Uri is what the share carries, and the row is deleted after.
 */
class GalleryPhotoRule(
    private val bytes: ByteArray,
) : ExternalResource() {
    lateinit var uri: Uri
        private set

    override fun before() {
        val resolver = targetContext().contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "share-${UUID.randomUUID()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            }
        uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "MediaStore insert" }
        checkNotNull(resolver.openOutputStream(uri)) { "MediaStore stream" }.use { it.write(bytes) }
    }

    override fun after() {
        targetContext().contentResolver.delete(uri, null, null)
    }
}

/** Clears any share a test left waiting, before and after, so one test's share never reaches another. */
class FreshShareRule : ExternalResource() {
    override fun before() = clear()

    override fun after() = clear()

    private fun clear() {
        PendingShare.share.value?.let(PendingShare::consume)
    }
}

/**
 * [awaitLaunchPreKeyRefresh] with a longer, named bound: a share launches a cold MainActivity, and on the emulator its
 * first pre-key pool generation (verification of libsignal classes included) was measured past the shared 10 s
 * bound while it was still running (logcat in docs/evidence/msgr-28-3-android.md). Waits for PUT /v1/keys to reach
 * the relay, then for the protocol lock it held, both within [PREKEY_SETTLE_MS].
 */
fun MailboxServer.awaitSharePreKeyRefresh() {
    val deadline = SystemClock.uptimeMillis() + PREKEY_SETTLE_MS
    while (SystemClock.uptimeMillis() < deadline && received.none { it.startsWith("PUT /v1/keys\n") }) {
        SystemClock.sleep(PREKEY_POLL_MS)
    }
    assertTrue(
        "the launch's pre-key refresh never reached the relay within $PREKEY_SETTLE_MS ms",
        received.any { it.startsWith("PUT /v1/keys\n") },
    )
    runBlocking { withTimeout(PREKEY_SETTLE_MS) { PreKeySync.mutex.withLock { } } }
}

/** The bound of [awaitSharePreKeyRefresh]. */
const val PREKEY_SETTLE_MS = 45_000L
private const val PREKEY_POLL_MS = 100L

/** The composer field's current text (its EditableText semantics). */
fun ComposeTestRule.composerText(): String? = onAllNodes(hasTestTag(ConversationTags.COMPOSER_FIELD))
    .fetchSemanticsNodes()
    .singleOrNull()
    ?.config
    ?.getOrNull(SemanticsProperties.EditableText)
    ?.text

/** A 64-byte slice from the middle of [bytes]: no ciphertext, JSON or re-encode contains it by chance. */
fun probeOf(bytes: ByteArray): ByteArray {
    val length = minOf(PROBE_BYTES, bytes.size)
    val start = (bytes.size - length) / 2
    return bytes.copyOfRange(start, start + length)
}

/** The plaintext of [ciphertext] under [pointer], digest checked first — what the receiving device reads. */
fun openBlob(
    ciphertext: ByteArray,
    pointer: AttachmentPointer,
): ByteArray {
    val out = ByteArrayOutputStream()
    AttachmentCipher().decrypt(
        ciphertext.size.toLong(),
        { ByteArrayInputStream(ciphertext) },
        out,
        pointer.key,
        pointer.nonce,
        pointer.digest,
    )
    return out.toByteArray()
}

/**
 * Every regular file under the app's private and external storage roots — cacheDir, filesDir, externalCacheDir,
 * getExternalFilesDir(null) — plus msgr.db's databases directory, by absolute path to its SHA-256, so a later snapshot
 * shows exactly which files a share added or changed.
 */
fun storageSnapshot(): Map<String, String> {
    val context = targetContext()
    val roots =
        listOfNotNull(
            context.cacheDir,
            context.filesDir,
            context.externalCacheDir,
            context.getExternalFilesDir(null),
            context.getDatabasePath("msgr.db").parentFile,
        )
    return roots
        .flatMap { root -> root.walkTopDown().filter(File::isFile).toList() }
        .associate { it.absolutePath to sha256(it) }
}

private fun sha256(file: File): String = runCatching {
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toByteString().hex()
}.getOrDefault("unreadable")

/** True when these bytes begin with a JPEG's SOI + marker (FF D8 FF), anywhere a plaintext photo would. */
fun File.startsLikeJpeg(): Boolean = runCatching { readBytes().isJpeg() }.getOrDefault(false)

/** True when this file's bytes contain [probe] anywhere. */
fun File.holds(probe: ByteArray): Boolean = runCatching {
    readBytes().toByteString().indexOf(probe.toByteString()) >= 0
}.getOrDefault(false)

private const val PROBE_BYTES = 64
