package app.msgr.core.messaging

import app.msgr.core.attachments.BlobTransport
import app.msgr.core.groups.InMemoryGroupStore
import app.msgr.core.keys.KeyCountResponse
import app.msgr.core.keys.KeysJson
import app.msgr.core.keys.OneTimeKeyBody
import app.msgr.core.keys.PreKeyManager
import app.msgr.core.keys.PreKeyUploadResult
import app.msgr.core.keys.SignedKeyBody
import app.msgr.core.keys.UploadKeysRequest
import app.msgr.core.log.Logger
import app.msgr.core.profile.InMemoryNicknameStore
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfileKeyShare
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.screenshots.InMemoryScreenshotPolicyStore
import app.msgr.core.screenshots.ScreenshotInbound
import app.msgr.core.screenshots.ScreenshotLockFeedback
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import app.msgr.core.stories.InMemoryStoryStore
import app.msgr.core.stories.StoryReceiver
import org.signal.libsignal.protocol.IdentityKeyPair
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * An in-memory msgr relay for the messaging tests: PUT /keys, GET /keys/count, GET /keys/{aci}/{deviceId or *} (a
 * one-time key is removed when served, like MSGR-1.5-SERVER) and PUT /messages/{aci} with MSGR-1.6-SERVER's device
 * checks — 409 when the batch misses or adds a device, 410 when a registration id is stale — delivering accepted
 * envelopes into per-device mailboxes. Every request is recorded with its caller, and PUT /messages answers can be
 * scripted for one-off failures. Synchronous: a test pumps mailboxes itself, so nothing ever waits.
 *
 * MSGR-3.7-ANDROID's pull path too: GET /messages serves the caller's mailbox oldest first in pages of
 * [MAILBOX_PAGE] with `more`, without removing anything; DELETE /messages/{guid} removes one envelope (404 when it is
 * not there); and [recordSocketAck] notes a socket ack frame WITHOUT removing the envelope, so a test can serve the
 * same envelope over both paths.
 *
 * MSGR-5.4-ANDROID's attachments too: POST /attachments/upload-url mints an id and a presigned-style
 * `https://blobs.test/<id>` URL, GET /attachments/{id}/download-url answers for a stored object, and [blobTransport]
 * is the object store — its PUTs and GETs land in the SAME ordered [calls] list (path = the absolute URL,
 * [Call.bodyLength] = the bytes streamed), so a test sees the API and object-store legs interleaved.
 *
 * MSGR-2.5-SERVER's block list too (MSGR-5.6-ANDROID): PUT and DELETE /accounts/blocks/{aci} (204, idempotent) and
 * GET /accounts/blocks `{blocks}`, per caller account. Like the other routes it only records and answers; it does not
 * drop a blocked sender's batches, so a test can still deliver one to prove the client drops it.
 *
 * MSGR-7.1-SERVER's device list too (MSGR-7.2-ANDROID): GET /devices lists the caller account's registered devices.
 * A PUT /messages to the caller's OWN aci leaves the calling device out of the expected set, as the server does, so a
 * sentSync batch addresses every own device except the sender.
 */
// detekt ReturnCount: each route handler refuses with an early HTTP answer, as the server's handlers do.
@Suppress("ReturnCount")
class FakeRelay {
    /** One recorded request and the device that made it. */
    class Call(
        val callerAci: String,
        val callerDevice: Int,
        val request: HttpRequest,
        /** For an object-store PUT: how many bytes the body streamed. */
        val bodyLength: Long? = null,
        /** For an object-store PUT: the headers it carried. */
        val headers: Map<String, String> = emptyMap(),
    ) {
        val method: HttpMethod get() = request.method
        val path: String get() = request.path

        override fun toString(): String = "${request.method} ${request.path} from $callerAci.$callerDevice"
    }

    private class Device(
        var registrationId: Int,
    ) {
        var signedPreKey: SignedKeyBody? = null
        var lastResort: SignedKeyBody? = null
        val oneTime = ArrayDeque<OneTimeKeyBody>()
        val pqOneTime = ArrayDeque<SignedKeyBody>()
    }

    private val devices = LinkedHashMap<Pair<String, Int>, Device>()
    private val identityKeys = HashMap<String, String>()
    private val mailboxes = HashMap<Pair<String, Int>, ArrayDeque<IncomingEnvelope>>()
    private val scriptedPuts = ArrayDeque<() -> HttpResponse>()
    private val blobs = HashMap<String, ByteArray>()
    private val declaredLengths = HashMap<String, Long>()
    private val blockLists = HashMap<String, LinkedHashSet<String>>()

    /** The acis [aci] blocks, oldest first (tests also seed it). */
    fun blocksOf(aci: String): MutableSet<String> = blockLists.getOrPut(aci) { LinkedHashSet() }

    /** The object store's contents, by attachment id (tests tamper with them). */
    val storedBlobs: MutableMap<String, ByteArray> get() = blobs

    /** The status the next object-store PUT answers instead of storing (null: store normally). */
    var blobPutStatus: Int? = null

    /** Every request, in order. */
    val calls = mutableListOf<Call>()

    /**
     * MSGR-6.2-ANDROID: routes answered before the relay's own (the fake group server's); null from it falls through.
     */
    var extraRoutes: ((callerAci: String, callerDevice: Int, request: HttpRequest) -> HttpResponse?)? = null

    /** The registration id of every device of [aci], by device id (the fake group server's device checks). */
    fun registrationIds(aci: String): Map<Int, Int> {
        val owned = devices.filterKeys { it.first == aci }
        return owned.map { (key, device) -> key.second to device.registrationId }.toMap()
    }

    /** Puts [envelope] in device [deviceId] of [aci]'s mailbox, as an accepted batch does. */
    fun deliver(
        aci: String,
        deviceId: Int,
        envelope: IncomingEnvelope,
    ) {
        mailboxes.getOrPut(aci to deviceId) { ArrayDeque() } += envelope
    }

    /** Every socket ack frame recorded by [recordSocketAck], as (aci.deviceId, frame text), in order. */
    val socketAcks = mutableListOf<Pair<String, String>>()

    /** Notes that device [deviceId] of [aci] sent socket frame [frame]; the mailbox keeps the envelope. */
    fun recordSocketAck(
        aci: String,
        deviceId: Int,
        frame: String,
    ) {
        socketAcks += "$aci.$deviceId" to frame
    }

    /** The envelopes waiting for device [deviceId] of [aci], oldest first, left in place. */
    fun pending(
        aci: String,
        deviceId: Int,
    ): List<IncomingEnvelope> = mailboxes[aci to deviceId]?.toList().orEmpty()

    /** [envelope] as the JSON text the server sends as a socket frame and inside a GET /messages page. */
    fun frameOf(envelope: IncomingEnvelope): String = MessagingJson.encodeToString(envelope.toWire())

    /** Adds (or re-registers) device [deviceId] of [aci] with [registrationId]. */
    fun register(
        aci: String,
        deviceId: Int,
        registrationId: Int,
    ) {
        devices.getOrPut(aci to deviceId) { Device(registrationId) }.registrationId = registrationId
    }

    /** Removes device [deviceId] of [aci] (unlinked): a batch still addressing it gets a 409 extraDevices. */
    fun unregister(
        aci: String,
        deviceId: Int,
    ) {
        devices.remove(aci to deviceId)
    }

    /** The next PUT /messages calls answer [replies] in order (an IOException reply throws), skipping the checks. */
    fun scriptPutMessages(vararg replies: () -> HttpResponse) {
        scriptedPuts += replies
    }

    /** What device [deviceId] of [aci] talks through: every request it sends is authenticated as that device. */
    fun transport(
        aci: String,
        deviceId: Int,
    ): HttpTransport = object : HttpTransport {
        override fun execute(request: HttpRequest): HttpResponse {
            calls += Call(aci, deviceId, request)
            return handle(aci, deviceId, request)
        }
    }

    /**
     * The object store as device [deviceId] of [aci] reaches it: absolute URLs, no msgr credential. A PUT must stream
     * exactly the length the upload URL was minted for, as S3 enforces for a presigned content-length.
     */
    fun blobTransport(
        aci: String,
        deviceId: Int,
    ): BlobTransport = object : BlobTransport {
        override fun put(
            url: String,
            headers: Map<String, String>,
            contentLength: Long,
            open: () -> InputStream,
        ): Int {
            val body = open().use { it.readBytes() }
            calls += Call(aci, deviceId, HttpRequest(HttpMethod.PUT, url, null, false), body.size.toLong(), headers)
            val id = url.removePrefix(BLOB_BASE)
            val declared = declaredLengths[id] ?: return 403
            blobPutStatus?.let { return it }
            if (body.size.toLong() != declared || contentLength != declared) return 403
            blobs[id] = body
            return 200
        }

        override fun get(
            url: String,
            sink: OutputStream,
        ): Int {
            calls += Call(aci, deviceId, HttpRequest(HttpMethod.GET, url, null, false))
            val body = blobs[url.removePrefix(BLOB_BASE)] ?: return 404
            sink.write(body)
            return 200
        }
    }

    /** Takes every envelope waiting for device [deviceId] of [aci], oldest first. */
    fun drain(
        aci: String,
        deviceId: Int,
    ): List<IncomingEnvelope> {
        val box = mailboxes[aci to deviceId] ?: return emptyList()
        return box.toList().also { box.clear() }
    }

    /** Every accepted-or-not PUT /messages body [callerAci] sent to [destinationAci], in order. */
    internal fun putsFrom(
        callerAci: String,
        destinationAci: String,
    ): List<SubmitMessagesRequest> = calls
        .filter { it.callerAci == callerAci && it.method == HttpMethod.PUT && it.path == "/messages/$destinationAci" }
        .map { MessagingJson.decodeFromString<SubmitMessagesRequest>(checkNotNull(it.request.jsonBody)) }

    // detekt CyclomaticComplexMethod: one flat route table, the shape of the server's router; splitting it would hide
    // which route answers what.
    @Suppress("CyclomaticComplexMethod")
    private fun handle(
        callerAci: String,
        callerDevice: Int,
        request: HttpRequest,
    ): HttpResponse {
        extraRoutes?.invoke(callerAci, callerDevice, request)?.let { return it }
        val parts = request.path.trim('/').split('/')
        return when {
            request.method == HttpMethod.PUT && request.path == "/keys" -> uploadKeys(callerAci, callerDevice, request)
            request.method == HttpMethod.GET && request.path == "/keys/count" -> counts(callerAci, callerDevice)
            request.method == HttpMethod.GET && parts.size == 3 && parts[0] == "keys" -> bundles(parts[1], parts[2])
            request.method == HttpMethod.PUT && parts.size == 2 && parts[0] == "messages" ->
                scriptedPuts.removeFirstOrNull()?.invoke() ?: submit(callerAci, callerDevice, parts[1], request)
            request.method == HttpMethod.GET && request.path == "/messages" -> page(callerAci, callerDevice)
            request.method == HttpMethod.GET && request.path == "/devices" -> listDevices(callerAci)
            request.method == HttpMethod.DELETE && parts.size == 2 && parts[0] == "messages" ->
                deleteEnvelope(callerAci, callerDevice, parts[1])
            parts.size == 3 && parts[0] == "accounts" && parts[1] == "blocks" ->
                block(callerAci, request.method, parts[2])
            request.method == HttpMethod.GET && request.path == "/accounts/blocks" ->
                HttpResponse(200, blocksOf(callerAci).joinToString(",", """{"blocks":[""", "]}") { "\"$it\"" })
            request.method == HttpMethod.POST && request.path == "/attachments/upload-url" -> uploadUrl(request)
            request.method == HttpMethod.GET && parts.size == 3 && parts[0] == "attachments" ->
                downloadUrl(parts[1])
            else -> HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
        }
    }

    private fun uploadKeys(
        aci: String,
        deviceId: Int,
        request: HttpRequest,
    ): HttpResponse {
        val device = devices[aci to deviceId] ?: return HttpResponse(401, "{}")
        val body = KeysJson.decodeFromString<UploadKeysRequest>(checkNotNull(request.jsonBody))
        identityKeys[aci] = body.identityKey
        body.signedPreKey?.let { device.signedPreKey = it }
        body.pqLastResortPreKey?.let { device.lastResort = it }
        device.oneTime += body.oneTimePreKeys
        device.pqOneTime += body.pqOneTimePreKeys
        return HttpResponse(200, "{}")
    }

    private fun counts(
        aci: String,
        deviceId: Int,
    ): HttpResponse {
        val device = devices[aci to deviceId] ?: return HttpResponse(401, "{}")
        return HttpResponse(200, KeysJson.encodeToString(KeyCountResponse(device.oneTime.size, device.pqOneTime.size)))
    }

    private fun bundles(
        aci: String,
        spec: String,
    ): HttpResponse {
        val identity = identityKeys[aci] ?: return HttpResponse(404, "{}")
        val served =
            devices
                .filterKeys { (owner, id) -> owner == aci && (spec == "*" || id.toString() == spec) }
                .mapNotNull { (key, device) ->
                    val signed = device.signedPreKey ?: return@mapNotNull null
                    val pq = device.pqOneTime.removeFirstOrNull() ?: device.lastResort ?: return@mapNotNull null
                    DeviceBundle(key.second, device.registrationId, signed, device.oneTime.removeFirstOrNull(), pq)
                }
        if (served.isEmpty()) return HttpResponse(404, "{}")
        return HttpResponse(200, MessagingJson.encodeToString(KeyBundleResponse(identity, served)))
    }

    private fun submit(
        callerAci: String,
        callerDevice: Int,
        destinationAci: String,
        request: HttpRequest,
    ): HttpResponse {
        val body = MessagingJson.decodeFromString<SubmitMessagesRequest>(checkNotNull(request.jsonBody))
        val registered =
            devices.filterKeys { (owner, id) -> owner == destinationAci && !(owner == callerAci && id == callerDevice) }
        val addressed = body.messages.map { it.destinationDeviceId }.toSet()
        val missing = registered.keys.map { it.second }.filter { it !in addressed }.sorted()
        val extra = addressed.filter { (destinationAci to it) !in registered }.sorted()
        if (missing.isNotEmpty() || extra.isNotEmpty()) return mismatch(missing, extra)
        val stale =
            body.messages
                .filter {
                    registered[destinationAci to it.destinationDeviceId]?.registrationId != it.destinationRegistrationId
                }
                .map { it.destinationDeviceId }
        if (stale.isNotEmpty()) return staleDevices(stale)
        body.messages.forEach { envelope ->
            mailboxes.getOrPut(destinationAci to envelope.destinationDeviceId) { ArrayDeque() } +=
                IncomingEnvelope(
                    guid = UUID.randomUUID().toString(),
                    type = envelope.type,
                    sourceAci = callerAci,
                    sourceDeviceId = callerDevice,
                    timestamp = body.timestamp,
                    content = envelope.content,
                )
        }
        return HttpResponse(200, "{}")
    }

    /** GET /devices (MSGR-7.1-SERVER's shape): every registered device of [aci], by id. */
    private fun listDevices(aci: String): HttpResponse {
        val rows =
            devices.keys
                .filter { it.first == aci }
                .map { it.second }
                .sorted()
                .joinToString(",") { """{"deviceId":$it,"name":null,"created":0,"lastSeen":0}""" }
        return HttpResponse(200, """{"devices":[$rows]}""")
    }

    private fun page(
        aci: String,
        deviceId: Int,
    ): HttpResponse {
        val box = mailboxes[aci to deviceId].orEmpty().toList()
        val page = MailboxPage(box.take(MAILBOX_PAGE).map { it.toWire() }, more = box.size > MAILBOX_PAGE)
        return HttpResponse(200, MessagingJson.encodeToString(page))
    }

    private fun deleteEnvelope(
        aci: String,
        deviceId: Int,
        guid: String,
    ): HttpResponse {
        val box = mailboxes[aci to deviceId] ?: return HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
        return if (box.removeAll { it.guid.equals(guid, ignoreCase = true) }) {
            HttpResponse(200, "{}")
        } else {
            HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
        }
    }

    private fun block(
        callerAci: String,
        method: HttpMethod,
        target: String,
    ): HttpResponse = when (method) {
        HttpMethod.PUT -> HttpResponse(204, "").also { blocksOf(callerAci) += target.lowercase() }
        HttpMethod.DELETE -> HttpResponse(204, "").also { blocksOf(callerAci) -= target.lowercase() }
        else -> HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
    }

    private fun uploadUrl(request: HttpRequest): HttpResponse {
        val length =
            Regex("""^\{"contentLength":(\d+)}$""").find(request.jsonBody.orEmpty())?.groupValues?.get(1)?.toLong()
                ?: return HttpResponse(400, """{"error":{"code":"BAD_REQUEST"}}""")
        if (length !in 1..MAX_ATTACHMENT_BYTES) return HttpResponse(400, """{"error":{"code":"BAD_REQUEST"}}""")
        val id = UUID.randomUUID().toString()
        declaredLengths[id] = length
        return HttpResponse(
            200,
            """{"attachmentId":"$id","uploadUrl":"$BLOB_BASE$id","uploadHeaders":{"content-length":"$length"}}""",
        )
    }

    private fun downloadUrl(id: String): HttpResponse = if (id in blobs) {
        HttpResponse(200, """{"downloadUrl":"$BLOB_BASE$id"}""")
    } else {
        HttpResponse(404, """{"error":{"code":"NOT_FOUND"}}""")
    }

    private fun IncomingEnvelope.toWire(): WireEnvelope {
        val source = sourceAci
        return WireEnvelope(guid, type, source, sourceDeviceId, timestamp, content, groupId)
    }

    /** Reply builders shared with tests that script answers. */
    companion object {
        /** Where the fake object store's presigned URLs point. */
        const val BLOB_BASE = "https://blobs.test/"

        /** msgr-server's ATTACHMENT_MAX_BYTES: the largest content-length an upload URL is minted for. */
        const val MAX_ATTACHMENT_BYTES = 104_857_600L

        /** Envelopes per GET /messages page, as MSGR-1.7-SERVER serves them. */
        const val MAILBOX_PAGE = 100

        /** The 409 MSGR-1.6-SERVER sends, error envelope included. */
        fun mismatch(
            missing: List<Int>,
            extra: List<Int>,
        ): HttpResponse = HttpResponse(
            409,
            """{"error":{"code":"MISMATCHED_DEVICES","message":"m","requestId":"r"},""" +
                """"missingDevices":${missing.joinToString(",", "[", "]")},""" +
                """"extraDevices":${extra.joinToString(",", "[", "]")}}""",
        )

        /** The 410 MSGR-1.6-SERVER sends. */
        fun staleDevices(stale: List<Int>): HttpResponse = HttpResponse(
            410,
            """{"error":{"code":"STALE_DEVICES","message":"m","requestId":"r"},""" +
                """"staleDevices":${stale.joinToString(",", "[", "]")}}""",
        )

        /** A reply that never arrives. */
        fun offline(): HttpResponse = throw IOException("offline")
    }
}

/** Records every log line, so a test can prove no body ever reached the Logger. */
class RecordingLogger : Logger {
    val lines = mutableListOf<String>()

    override fun info(
        tag: String,
        event: String,
    ) {
        lines += "$tag $event"
    }

    override fun warn(
        tag: String,
        event: String,
    ) {
        lines += "$tag $event"
    }

    override fun error(
        tag: String,
        event: String,
        throwable: Throwable,
    ) {
        lines += "$tag $event ${throwable.javaClass.name} ${throwable.message}"
    }
}

/**
 * One msgr device wired the way :app wires it, over in-memory stores and [relay]: registered, with its pre-keys
 * uploaded through the real [PreKeyManager]. [identity] is shared by every device of one account.
 */
// detekt LongParameterList: every parameter is defaulted; tests name the one or two they vary.
@Suppress("LongParameterList")
class Party(
    val aci: String,
    private val relay: FakeRelay,
    clock: () -> Long,
    val deviceId: Int = 1,
    registrationId: Int = (1..16_380).random(),
    identity: IdentityKeyPair = IdentityKeyPair.generate(),
    prefs: MessagingPrefs = object : MessagingPrefs {},
    val logger: RecordingLogger = RecordingLogger(),
    /** MSGR-2.8-ANDROID: shares this device's profile key in first messages; none unless a test passes one. */
    profileKeys: ProfileKeyShare? = null,
    /** MSGR-2.8-ANDROID: a peer's shared profile key. */
    onProfileKey: (String, ProfileKey) -> Unit = { _, _ -> },
) {
    val protocol = TofuInMemorySignalProtocolStore(identity, registrationId)
    val messages = InMemoryMessageStore()
    val http: HttpTransport = relay.transport(aci, deviceId)
    val blobs: BlobTransport = relay.blobTransport(aci, deviceId)
    val sender =
        MessageSender(protocol, http, logger, isBlocked = { messages.findDirectConversation(it)?.blocked == true })
    val typing = TypingState(clock)

    /** Which conversation is on screen; none unless a test says so. */
    var onScreen: String? = null

    /** MSGR-18.4-ANDROID: this device's private nicknames, where an own-aci nicknameSync is applied. */
    val nicknames = InMemoryNicknameStore()

    /** MSGR-23.2-ANDROID: this device's stories table, the groups a story may name, and the Stories switch. */
    val stories = InMemoryStoryStore()
    val storyGroups = InMemoryGroupStore(messages)
    var storiesOn = true

    /** MSGR-33.9-ANDROID: this device's screenshot-privacy state and its Block screenshots setting (on: unlocked). */
    val screenshots = InMemoryScreenshotPolicyStore()
    var blockScreenshots: Boolean? = true

    /**
     * What a CHANGED peer requirement triggers; nothing unless a test points it at [lockFeedback], so the many suites
     * that count requests never see an unasked screenshotLock.
     */
    var onTheirsChanged: (String) -> Unit = {}
    val lockFeedback = ScreenshotLockFeedback(messages, screenshots, sender, clock, { blockScreenshots }, logger)
    val receiver =
        MessageReceiver(
            protocol,
            protocol,
            messages,
            sender,
            typing,
            prefs,
            aci,
            clock,
            { it == onScreen },
            logger,
            onProfileKey,
            nicknames = nicknames,
            stories = StoryReceiver(stories, messages, storyGroups, { storiesOn }, logger),
            // MSGR-23.5-ANDROID: an incoming story reply's quote is resolved against this device's stories table.
            ownStory = { author, timestamp -> stories.find(author, timestamp) },
            screenshots = ScreenshotInbound(messages, screenshots, aci, { onTheirsChanged(it) }, logger),
        )
    val outbox = Outbox(messages, sender, aci, clock, screenshots, profileKeys = profileKeys)

    init {
        relay.register(aci, deviceId, registrationId)
        val upload = PreKeyManager(protocol, http, clock).initialUpload()
        check(upload == PreKeyUploadResult.Success) { "pre-key upload for $aci.$deviceId: $upload" }
    }

    /** Processes everything waiting in this device's mailbox, oldest first. */
    fun pump(): List<ReceiveResult> = relay.drain(aci, deviceId).map { receiver.process(it) }
}
