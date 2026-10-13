package app.msgr.android

import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.core.attachments.AttachmentCipher
import app.msgr.core.attachments.BlobTransport
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.rules.ExternalResource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** The GPS-tagged JPEG under androidTest/assets (MSGR-5.4-ANDROID AC3): GPS latitude/longitude and DateTimeOriginal. */
const val GPS_TAGGED_ASSET = "gps-tagged.jpg"

/** The test APK's own asset [name], read whole. */
fun testAsset(name: String): ByteArray = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

/** True when these bytes begin with a JPEG's SOI + marker (FF D8 FF). */
fun ByteArray.isJpeg(): Boolean = size >= 3 && this[0] == 0xFF.toByte() && this[1] == 0xD8.toByte() && this[2] == 0xFF.toByte()

/** filesDir/attachments of the app under test. */
fun attachmentsRoot(): File = File(targetContext().filesDir, "attachments")

/** Every regular file under filesDir/attachments (directories are not files), as relative paths. */
fun attachmentFiles(): List<String> {
    val root = attachmentsRoot()
    return root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }.toList()
}

/** Starts and ends each test with an empty filesDir/attachments and download staging directory. */
class FreshAttachmentsRule : ExternalResource() {
    override fun before() = clear()

    override fun after() = clear()

    private fun clear() {
        attachmentsRoot().deleteRecursively()
        File(targetContext().cacheDir, "attachments-download").deleteRecursively()
    }
}

/** [plaintext] sealed with the chunked AEAD under a fresh key: the ciphertext and the pointer that opens it. */
class SealedAttachment(
    val ciphertext: ByteArray,
    val pointer: AttachmentPointer,
) {
    companion object {
        fun of(
            plaintext: ByteArray,
            id: String,
            contentType: String = "image/jpeg",
            viewOnce: Boolean = false,
        ): SealedAttachment {
            val key = AttachmentCipher.newKey()
            val nonce = AttachmentCipher.newNonce()
            val out = ByteArrayOutputStream()
            val sealed = AttachmentCipher().encrypt(ByteArrayInputStream(plaintext), out, key, nonce)
            val pointer =
                AttachmentPointer(
                    attachmentId = id,
                    key = key,
                    nonce = nonce,
                    digest = sealed.digest,
                    size = plaintext.size.toLong(),
                    contentType = contentType,
                    viewOnce = viewOnce,
                )
            return SealedAttachment(out.toByteArray(), pointer)
        }
    }
}

/**
 * A fake msgr API + object store for attachments: upload-url mints `https://blobs.test/<id>`, download-url points at
 * a stored object, and the object store keeps what was PUT. Nothing leaves the device.
 */
class FakeAttachmentServer :
    HttpTransport,
    BlobTransport {
    val objects = HashMap<String, ByteArray>()
    private var next = 0

    override fun execute(request: HttpRequest): HttpResponse {
        val parts = request.path.trim('/').split('/')
        return when {
            request.method == HttpMethod.POST && request.path == "/attachments/upload-url" -> {
                val id = "00000000-0000-4000-8000-%012d".format(++next)
                val length = Regex("\\d+").find(request.jsonBody.orEmpty())?.value ?: "0"
                HttpResponse(
                    200,
                    """{"attachmentId":"$id","uploadUrl":"$BASE$id","uploadHeaders":{"content-length":"$length"}}""",
                )
            }
            request.method == HttpMethod.GET && parts.size == 3 && parts[1] in objects ->
                HttpResponse(200, """{"downloadUrl":"$BASE${parts[1]}"}""")
            else -> HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
        }
    }

    override fun put(
        url: String,
        headers: Map<String, String>,
        contentLength: Long,
        open: () -> InputStream,
    ): Int {
        objects[url.removePrefix(BASE)] = open().use { it.readBytes() }
        return 200
    }

    override fun get(
        url: String,
        sink: OutputStream,
    ): Int {
        val body = objects[url.removePrefix(BASE)] ?: return 404
        sink.write(body)
        return 200
    }

    private companion object {
        const val BASE = "https://blobs.test/"
    }
}
