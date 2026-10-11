package app.msgr.core.keys

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.state.PreKeyBundle
import java.io.IOException
import java.util.Base64

class PreKeyManagerTest {
    /** Answers each "METHOD path" from a script, in order, and records every request it was sent. */
    private class FakeTransport : HttpTransport {
        private val replies = mutableListOf<Pair<String, HttpResponse>>()
        val requests = mutableListOf<HttpRequest>()

        /** Called with each request before it is answered, e.g. to inspect the store at upload time. */
        var onRequest: (HttpRequest) -> Unit = {}

        fun script(vararg script: Pair<String, HttpResponse>) {
            replies += script
        }

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            onRequest(request)
            val key = "${request.method} ${request.path}"
            val index = replies.indexOfFirst { it.first == key }
            if (index < 0) throw IOException("no scripted reply for $key")
            return replies.removeAt(index).second
        }
    }

    private val identity = IdentityKeyPair.generate()
    private val store = TofuInMemorySignalProtocolStore(identity, REGISTRATION_ID)
    private val transport = FakeTransport()
    private var now = T0
    private val manager = PreKeyManager(store, transport, clock = { now })

    private fun ok(body: String = "{}") = HttpResponse(200, body)

    private fun counts(
        oneTime: Int,
        pqOneTime: Int,
    ) = ok("""{"oneTime":$oneTime,"pqOneTime":$pqOneTime}""")

    private fun HttpRequest.json(): JsonObject = Json.parseToJsonElement(checkNotNull(jsonBody)).jsonObject

    private fun JsonObject.array(name: String): JsonArray = getValue(name).jsonArray

    private fun JsonObject.bytes(name: String): ByteArray {
        val encoded = getValue(name).jsonPrimitive.content
        return Base64.getDecoder().decode(encoded)
    }

    /** The keyId of every entry of array [name]. */
    private fun JsonObject.keyIds(name: String): List<Int> = array(name).map {
        it.jsonObject.getValue("keyId").jsonPrimitive.int
    }

    private fun puts() = transport.requests.filter { it.method == HttpMethod.PUT && it.path == "/keys" }

    /** The registered, uploaded state every refresh() test starts from: initialUpload() succeeded at [T0]. */
    private fun uploaded() {
        transport.script("PUT /keys" to ok())
        val result = manager.initialUpload()
        assertEquals(PreKeyUploadResult.Success, result, "initialUpload returned $result")
        transport.requests.clear()
    }

    @Test
    fun `a Kyber wire key that is not 1568 bytes is refused, and a 1568-byte one gains its type byte`() {
        val raw = ByteArray(1568) { 1 }
        val serialized = kyberPublicKeyFromWire(raw)
        assertEquals(1569, serialized.size, "rebuilt key is ${serialized.size} bytes")
        assertEquals(0x08.toByte(), serialized[0], "rebuilt key type byte is ${serialized[0]}")
        assertThrows<IllegalArgumentException>("a 1569-byte wire key was accepted") {
            kyberPublicKeyFromWire(serialized)
        }
    }

    @Test
    fun `initialUpload sends 100 distinct one-time keys, 100 Kyber keys, and verifiable signed keys`() {
        transport.script("PUT /keys" to ok())

        val result = manager.initialUpload()

        assertEquals(PreKeyUploadResult.Success, result, "initialUpload returned $result")
        assertEquals(1, transport.requests.size, "requests sent: ${transport.requests.map { it.path }}")
        val request = transport.requests.single()
        assertEquals(HttpMethod.PUT, request.method, "method was ${request.method}")
        assertEquals("/keys", request.path, "path was ${request.path}")
        assertTrue(request.authenticated, "PUT /keys must carry the device credential")

        val body = request.json()
        assertTrue(identity.publicKey.serialize().contentEquals(body.bytes("identityKey")), "identityKey differs")
        val oneTime = body.array("oneTimePreKeys").map { it.jsonObject }
        val oneTimeIds = oneTime.map { it.getValue("keyId").jsonPrimitive.int }
        assertEquals(100, oneTime.size, "oneTimePreKeys has ${oneTime.size} entries")
        assertEquals(100, oneTimeIds.toSet().size, "oneTimePreKeys ids are not distinct: $oneTimeIds")
        val pqOneTime = body.array("pqOneTimePreKeys").map { it.jsonObject }
        assertEquals(100, pqOneTime.size, "pqOneTimePreKeys has ${pqOneTime.size} entries")

        val signed = body.getValue("signedPreKey").jsonObject
        val lastResort = body.getValue("pqLastResortPreKey").jsonObject
        val signedKeyBytes = signed.bytes("publicKey").size
        assertEquals(33, signedKeyBytes, "signedPreKey.publicKey is $signedKeyBytes bytes")
        oneTime.forEach { assertEquals(33, it.bytes("publicKey").size, "one-time key ${it["keyId"]} length") }
        assertEquals(
            1568,
            lastResort.bytes("publicKey").size,
            "pqLastResortPreKey.publicKey is ${lastResort.bytes("publicKey").size} bytes",
        )
        pqOneTime.forEach { assertEquals(1568, it.bytes("publicKey").size, "pq key ${it["keyId"]}") }
        val lastResortId = lastResort.getValue("keyId").jsonPrimitive.int
        val pqIds = pqOneTime.map { it.getValue("keyId").jsonPrimitive.int }
        assertFalse(lastResortId in pqIds, "last-resort id $lastResortId is also a one-time Kyber id")

        // libsignal 0.86.5 has no Curve.verifySignature; ECPublicKey.verifySignature is the same check. A Kyber key
        // travels raw (1568 bytes); its signature covers libsignal's serialized form (0x08 + raw), which is what a
        // sender's SessionBuilder verifies, so the reader rebuilds that form first.
        // AC1 as the ticket now states it: the signed pre-key verifies over its wire publicKey, every Kyber key over
        // 0x08 || publicKey (contracts/msgr-3-4-android.yaml).
        val identityPublic: ECPublicKey = identity.publicKey.publicKey
        val signedPublicKey = signed.bytes("publicKey")
        assertTrue(
            identityPublic.verifySignature(signedPublicKey, signed.bytes("signature")),
            "signature of signed pre-key ${signed["keyId"]} does not verify",
        )
        (pqOneTime + lastResort).forEach { key ->
            val publicKey = kyberPublicKeyFromWire(key.bytes("publicKey"))
            assertTrue(
                identityPublic.verifySignature(publicKey, key.bytes("signature")),
                "signature of Kyber key ${key["keyId"]} does not verify",
            )
            val stored = store.loadKyberPreKey(key.getValue("keyId").jsonPrimitive.int).keyPair.publicKey
            assertTrue(
                stored.serialize().contentEquals(KEMPublicKey(publicKey).serialize()),
                "Kyber key ${key["keyId"]} on the wire is not the stored key",
            )
        }
        assertNotNull(store.readMeta(PreKeyManager.META_INITIAL_UPLOAD_DONE), "initial_upload_done not set")
    }

    @Test
    fun `every record is stored before the upload, and a failed upload leaves the initial upload pending`() {
        var missingAtUpload: List<String>? = null
        transport.onRequest = { request ->
            val body = request.json()
            missingAtUpload =
                body.keyIds("oneTimePreKeys").filterNot(store::containsPreKey).map { "pre-key $it" } +
                body.keyIds("pqOneTimePreKeys").filterNot(store::containsKyberPreKey).map { "kyber $it" } +
                listOf("signedPreKey", "pqLastResortPreKey").mapNotNull { name ->
                    val id = body.getValue(name).jsonObject.getValue("keyId").jsonPrimitive.int
                    val present =
                        if (name == "signedPreKey") store.containsSignedPreKey(id) else store.containsKyberPreKey(id)
                    if (present) null else "$name $id"
                }
        }
        // No scripted reply: the transport throws IOException, as when the device is offline.

        val result = manager.initialUpload()

        assertEquals(PreKeyUploadResult.NetworkUnavailable, result, "initialUpload returned $result")
        assertEquals(emptyList<String>(), missingAtUpload, "records not stored when the upload was attempted")
        val kyberKept = store.loadKyberPreKeys().size
        assertEquals(101, kyberKept, "Kyber records kept after a failed upload (100 + last resort): $kyberKept")
        assertNull(store.readMeta(PreKeyManager.META_INITIAL_UPLOAD_DONE), "initial_upload_done set after a failure")
    }

    @Test
    fun `refresh retries a pending initial upload without overfilling what the server already holds`() {
        manager.initialUpload() // offline: no scripted reply
        transport.requests.clear()
        transport.script("GET /keys/count" to counts(oneTime = 100, pqOneTime = 95), "PUT /keys" to ok())

        val result = manager.refresh()

        assertEquals(PreKeyUploadResult.Success, result, "refresh returned $result")
        assertEquals(listOf("GET /keys/count", "PUT /keys"), transport.requests.map { "${it.method} ${it.path}" })
        val body = puts().single().json()
        val resent = body.array("oneTimePreKeys").size
        assertEquals(0, resent, "one-time keys re-sent: $resent")
        assertEquals(5, body.array("pqOneTimePreKeys").size, "pq keys: ${body.array("pqOneTimePreKeys").size}")
        assertTrue("signedPreKey" in body, "retry lacks the signed pre-key: ${body.keys}")
        assertTrue("pqLastResortPreKey" in body, "retry lacks the last-resort key: ${body.keys}")
        assertNotNull(store.readMeta(PreKeyManager.META_INITIAL_UPLOAD_DONE), "initial_upload_done not set")
    }

    @Test
    fun `a signed prekey older than two days is rotated and the old one is deleted seven days later`() {
        uploaded()
        val oldId = checkNotNull(store.readMeta(PreKeyManager.META_SIGNED_PREKEY_ID)).toInt()
        now = T0 + 49 * HOUR
        transport.script("PUT /keys" to ok(), "GET /keys/count" to counts(oneTime = 100, pqOneTime = 100))

        val rotated = manager.refresh()

        assertEquals(PreKeyUploadResult.Success, rotated, "refresh returned $rotated")
        val signed = puts().single().json().getValue("signedPreKey").jsonObject
        val newId = signed.getValue("keyId").jsonPrimitive.int
        assertNotEquals(oldId, newId, "rotation re-sent signed pre-key $oldId")
        assertEquals(oldId, store.loadSignedPreKey(oldId).id, "old signed pre-key must survive the rotation")
        assertEquals(newId.toString(), store.readMeta(PreKeyManager.META_SIGNED_PREKEY_ID))

        now += 7 * DAY
        transport.script("PUT /keys" to ok(), "GET /keys/count" to counts(oneTime = 100, pqOneTime = 100))
        manager.refresh()

        val deleted = runCatching { store.loadSignedPreKey(oldId) }.exceptionOrNull()
        assertTrue(deleted is InvalidKeyIdException, "loadSignedPreKey($oldId) seven days on threw $deleted")
    }

    @Test
    fun `a pool below ten is refilled to 100 with only that kind, and pools at ten are left alone`() {
        uploaded()
        now = T0 + 2 * HOUR
        transport.script("GET /keys/count" to counts(oneTime = 9, pqOneTime = 50), "PUT /keys" to ok())

        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        val body = puts().single().json()
        assertEquals(91, body.array("oneTimePreKeys").size, "oneTimePreKeys: ${body.array("oneTimePreKeys").size}")
        assertEquals(0, body.array("pqOneTimePreKeys").size, "pqOneTimePreKeys: ${body.array("pqOneTimePreKeys").size}")
        assertFalse("pqLastResortPreKey" in body, "a refill must never send a second last-resort key: ${body.keys}")
        assertFalse("signedPreKey" in body, "a refill must not re-send the signed pre-key: ${body.keys}")
        assertTrue("identityKey" in body, "identityKey missing: ${body.keys}")

        transport.requests.clear()
        now += 2 * HOUR
        transport.script("GET /keys/count" to counts(oneTime = 10, pqOneTime = 10))

        assertEquals(PreKeyUploadResult.Success, manager.refresh())
        assertEquals(emptyList<HttpRequest>(), puts(), "PUT /keys issued with both pools at 10")
    }

    @Test
    fun `refresh within an hour of the last one sends nothing`() {
        uploaded()
        now = T0 + 3 * HOUR
        store.writeMeta(PreKeyManager.META_LAST_REFRESH_AT, (now - 30 * MINUTE).toString())

        val result = manager.refresh()

        assertEquals(PreKeyUploadResult.Throttled, result, "refresh returned $result")
        assertEquals(emptyList<HttpRequest>(), transport.requests, "requests sent: ${transport.requests}")
    }

    @Test
    fun `a 409 on PUT keys is IdentityMismatch and is not retried`() {
        uploaded()
        now = T0 + 49 * HOUR // the signed pre-key is due, so the first request is the rotation PUT
        transport.script("PUT /keys" to HttpResponse(409, """{"error":{"code":"IDENTITY_MISMATCH"}}"""))

        val result = manager.refresh()

        assertEquals(PreKeyUploadResult.IdentityMismatch, result, "refresh returned $result")
        val sent = transport.requests.map { "${it.method} ${it.path}" }
        assertEquals(1, sent.size, "requests sent: $sent")
    }

    @Test
    fun `after a 409 the rejected batch is deleted and no later trigger sends anything`() {
        uploaded()
        now = T0 + 2 * HOUR
        transport.script(
            "GET /keys/count" to counts(oneTime = 9, pqOneTime = 5),
            "PUT /keys" to HttpResponse(409, """{"error":{"code":"IDENTITY_MISMATCH"}}"""),
        )

        assertEquals(PreKeyUploadResult.IdentityMismatch, manager.refresh())

        val body = puts().single().json()
        val keptPreKeys = body.keyIds("oneTimePreKeys").filter(store::containsPreKey)
        assertEquals(emptyList<Int>(), keptPreKeys, "rejected one-time keys still stored")
        val keptKyber = body.keyIds("pqOneTimePreKeys").filter(store::containsKyberPreKey)
        assertEquals(emptyList<Int>(), keptKyber, "rejected Kyber keys still stored")

        transport.requests.clear()
        now += 3 * DAY
        val again = manager.refresh()
        assertEquals(PreKeyUploadResult.IdentityMismatch, again, "refresh after a 409 returned $again")
        assertEquals(emptyList<HttpRequest>(), transport.requests, "requests sent after a 409: ${transport.requests}")
    }

    @Test
    fun `an initial upload the server rejects deletes its whole batch and backs off for an hour`() {
        transport.script("PUT /keys" to HttpResponse(500, "{}"))

        val result = manager.initialUpload()

        assertEquals(PreKeyUploadResult.Unexpected(500), result, "initialUpload returned $result")
        val body = puts().single().json()
        val signedId = body.getValue("signedPreKey").jsonObject.getValue("keyId").jsonPrimitive.int
        assertFalse(store.containsSignedPreKey(signedId), "rejected signed pre-key $signedId still stored")
        assertEquals(emptyList<Int>(), body.keyIds("oneTimePreKeys").filter(store::containsPreKey))
        val kyberLeft = store.loadKyberPreKeys().map { it.id }
        assertEquals(emptyList<Int>(), kyberLeft, "Kyber keys (incl. last resort) left after a rejection")

        transport.requests.clear()
        now = T0 + 30 * MINUTE
        val backedOff = manager.refresh()
        assertEquals(PreKeyUploadResult.Throttled, backedOff, "refresh 30 min after a rejection returned $backedOff")
        assertEquals(emptyList<HttpRequest>(), transport.requests, "requests sent while backing off")

        now = T0 + HOUR
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0), "PUT /keys" to ok())
        assertEquals(PreKeyUploadResult.Success, manager.refresh(), "retry an hour after the rejection")
    }

    @Test
    fun `a key count outside 0 to 100 is Unexpected and generates nothing`() {
        uploaded()
        val before = store.loadKyberPreKeys().size
        listOf(-5 to 100, 100 to -1, 101 to 100, 100 to Int.MIN_VALUE).forEachIndexed { i, (oneTime, pqOneTime) ->
            now = T0 + (2 + 2 * i) * HOUR
            transport.script("GET /keys/count" to counts(oneTime, pqOneTime))

            val result = manager.refresh()

            assertEquals(PreKeyUploadResult.Unexpected(200), result, "counts $oneTime/$pqOneTime returned $result")
        }
        assertEquals(emptyList<HttpRequest>(), puts(), "PUT /keys issued for an out-of-range count")
        assertEquals(before, store.loadKyberPreKeys().size, "Kyber keys generated for an out-of-range count")
    }

    @Test
    fun `pre-key ids wrap from 0xFFFFFF back to 1`() {
        uploaded()
        now = T0 + 2 * HOUR
        store.writeMeta(PreKeyManager.META_NEXT_PREKEY_ID, (0xFFFFFF - 1).toString())
        transport.script("GET /keys/count" to counts(oneTime = 7, pqOneTime = 100), "PUT /keys" to ok())

        manager.refresh()

        val ids = puts().single().json().keyIds("oneTimePreKeys")
        assertEquals(listOf(0xFFFFFE, 0xFFFFFF, 1, 2), ids.take(4), "ids around the wrap: ${ids.take(4)}")
        assertTrue(ids.all { it in 1..0xFFFFFF }, "an id left the 24-bit range: ${ids.filter { it !in 1..0xFFFFFF }}")
    }

    @Test
    fun `a decrypted pre-key message consumes one-time prekey 7 and Kyber 7 but keeps the last-resort key`() {
        transport.script("PUT /keys" to ok())
        assertEquals(PreKeyUploadResult.Success, manager.initialUpload())
        // Ids start at 1 and the last-resort Kyber key is minted first, so one-time 7 and Kyber 7 are pool keys.
        val body = puts().single().json()
        val lastResortId = body.getValue("pqLastResortPreKey").jsonObject.getValue("keyId").jsonPrimitive.int
        val pqIds = body.array("pqOneTimePreKeys").map { it.jsonObject.getValue("keyId").jsonPrimitive.int }
        assertTrue(7 in pqIds && lastResortId != 7, "Kyber 7 is not a one-time key: last resort $lastResortId")
        val signed = store.loadSignedPreKey(checkNotNull(store.readMeta(PreKeyManager.META_SIGNED_PREKEY_ID)).toInt())
        val bundle =
            PreKeyBundle(
                REGISTRATION_ID,
                DEVICE_ID,
                7,
                store.loadPreKey(7).keyPair.publicKey,
                signed.id,
                signed.keyPair.publicKey,
                signed.signature,
                identity.publicKey,
                7,
                store.loadKyberPreKey(7).keyPair.publicKey,
                store.loadKyberPreKey(7).signature,
            )
        val alice = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), ALICE_REGISTRATION_ID)
        SessionBuilder(alice, BOB).process(bundle)
        val message = SessionCipher(alice, BOB).encrypt("hello".toByteArray())
        assertEquals(CiphertextMessage.PREKEY_TYPE, message.type, "first message type ${message.type}")

        val plaintext = SessionCipher(store, ALICE).decrypt(PreKeySignalMessage(message.serialize()))

        assertEquals("hello", String(plaintext), "decrypted to '${String(plaintext)}'")
        assertFalse(store.containsPreKey(7), "one-time pre-key 7 survived its pre-key message")
        assertThrows<InvalidKeyIdException>("Kyber one-time pre-key 7 survived its pre-key message") {
            store.loadKyberPreKey(7)
        }
        assertEquals(lastResortId, store.loadKyberPreKey(lastResortId).id, "last-resort Kyber key not loadable")
    }

    /** A refill at server counts 0/0 whose PUT gets no answer; returns its body. Starts from [uploaded]. */
    private fun unansweredRefill(): JsonObject {
        uploaded()
        now = T0 + 2 * HOUR
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0)) // no PUT reply: IOException
        val result = manager.refresh()
        assertEquals(PreKeyUploadResult.NetworkUnavailable, result, "unanswered refill returned $result")
        return puts().single().json().also { transport.requests.clear() }
    }

    private fun pendingMarkers() = listOf(
        PreKeyManager.META_PENDING_PREKEYS,
        PreKeyManager.META_PENDING_KYBER_PREKEYS,
        PreKeyManager.META_PENDING_LAST_RESORT_ID,
    ).associateWith(store::readMeta).filterValues { it != null }

    @Test
    fun `a refill whose PUT got no answer re-sends the same keys on the next trigger instead of storing a new batch`() {
        val first = unansweredRefill()
        val kyberStored = store.loadKyberPreKeys().size

        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0))
        assertEquals(PreKeyUploadResult.NetworkUnavailable, manager.refresh())

        val second = puts().single().json()
        assertEquals(first.keyIds("oneTimePreKeys"), second.keyIds("oneTimePreKeys"), "one-time ids changed")
        assertEquals(first.keyIds("pqOneTimePreKeys"), second.keyIds("pqOneTimePreKeys"), "Kyber ids changed")
        val kyberAfter = store.loadKyberPreKeys().size
        assertEquals(kyberStored, kyberAfter, "Kyber records grew from $kyberStored to $kyberAfter on a retry")

        transport.requests.clear()
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0), "PUT /keys" to ok())
        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        val third = puts().single().json()
        assertEquals(first.keyIds("oneTimePreKeys"), third.keyIds("oneTimePreKeys"), "one-time ids changed")
        assertEquals(first.keyIds("pqOneTimePreKeys"), third.keyIds("pqOneTimePreKeys"), "Kyber ids changed")
        assertEquals(emptyMap<String, String>(), pendingMarkers(), "pending markers left after a success")
    }

    @Test
    fun `records of an unanswered refill are kept, not re-sent, once the count shows the server holds them`() {
        val first = unansweredRefill()
        transport.script("GET /keys/count" to counts(oneTime = 100, pqOneTime = 100))

        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        assertEquals(emptyList<HttpRequest>(), puts(), "PUT /keys issued although the server holds the batch")
        assertEquals(emptyList<Int>(), first.keyIds("oneTimePreKeys").filterNot(store::containsPreKey))
        assertEquals(emptyList<Int>(), first.keyIds("pqOneTimePreKeys").filterNot(store::containsKyberPreKey))
        assertEquals(emptyMap<String, String>(), pendingMarkers(), "pending markers left after delivery showed")
    }

    @Test
    fun `a count above the one an unanswered refill saw tops up with fresh keys and keeps the delivered ones`() {
        val first = unansweredRefill()
        transport.script("GET /keys/count" to counts(oneTime = 5, pqOneTime = 5), "PUT /keys" to ok())

        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        val body = puts().single().json()
        val oneTime = body.keyIds("oneTimePreKeys")
        val pq = body.keyIds("pqOneTimePreKeys")
        assertEquals(95, oneTime.size, "one-time keys sent: ${oneTime.size}")
        assertEquals(95, pq.size, "Kyber keys sent: ${pq.size}")
        assertEquals(emptySet<Int>(), oneTime.intersect(first.keyIds("oneTimePreKeys").toSet()), "re-sent one-time")
        assertEquals(emptySet<Int>(), pq.intersect(first.keyIds("pqOneTimePreKeys").toSet()), "re-sent Kyber")
        assertEquals(emptyList<Int>(), first.keyIds("oneTimePreKeys").filterNot(store::containsPreKey))
        assertEquals(emptyList<Int>(), first.keyIds("pqOneTimePreKeys").filterNot(store::containsKyberPreKey))
    }

    @Test
    fun `a pending key consumed by a pre-key message is not re-sent and the shortfall is topped up`() {
        val first = unansweredRefill()
        val firstOneTime = first.keyIds("oneTimePreKeys")
        val firstPq = first.keyIds("pqOneTimePreKeys")
        store.removePreKey(firstOneTime.first()) // as a decrypted pre-key message would
        store.removeKyberPreKey(firstPq.first())
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0), "PUT /keys" to ok())

        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        val body = puts().single().json()
        val oneTime = body.keyIds("oneTimePreKeys")
        val pq = body.keyIds("pqOneTimePreKeys")
        assertEquals(100, oneTime.size, "one-time keys sent: ${oneTime.size}")
        assertEquals(100, pq.size, "Kyber keys sent: ${pq.size}")
        assertEquals(firstOneTime.drop(1), oneTime.filter { it in firstOneTime }, "re-sent one-time ids")
        assertEquals(firstPq.drop(1), pq.filter { it in firstPq }, "re-sent Kyber ids")
        assertEquals(1, oneTime.count { it !in firstOneTime }, "new one-time ids: ${oneTime - firstOneTime.toSet()}")
        assertEquals(1, pq.count { it !in firstPq }, "new Kyber ids: ${pq - firstPq.toSet()}")
    }

    @Test
    fun `a refused re-send deletes only its fresh keys and keeps the re-sent ones pending`() {
        val first = unansweredRefill()
        val firstOneTime = first.keyIds("oneTimePreKeys")
        val firstPq = first.keyIds("pqOneTimePreKeys")
        store.removePreKey(firstOneTime.first())
        store.removeKyberPreKey(firstPq.first())
        transport.script(
            "GET /keys/count" to counts(oneTime = 0, pqOneTime = 0),
            "PUT /keys" to HttpResponse(500, "{}"),
        )

        assertEquals(PreKeyUploadResult.Unexpected(500), manager.refresh())

        val body = puts().single().json()
        val freshOneTime = body.keyIds("oneTimePreKeys") - firstOneTime.toSet()
        val freshPq = body.keyIds("pqOneTimePreKeys") - firstPq.toSet()
        assertEquals(1, freshOneTime.size, "fresh one-time ids: $freshOneTime")
        assertEquals(emptyList<Int>(), freshOneTime.filter(store::containsPreKey), "refused fresh one-time key kept")
        assertEquals(emptyList<Int>(), freshPq.filter(store::containsKyberPreKey), "refused fresh Kyber key kept")
        assertEquals(emptyList<Int>(), firstOneTime.drop(1).filterNot(store::containsPreKey), "re-sent key deleted")
        assertEquals(emptyList<Int>(), firstPq.drop(1).filterNot(store::containsKyberPreKey), "re-sent Kyber deleted")
        assertEquals(
            "0:" + firstOneTime.drop(1).joinToString(","),
            store.readMeta(PreKeyManager.META_PENDING_PREKEYS),
            "one-time marker after a refused re-send",
        )
        assertEquals(
            "0:" + firstPq.drop(1).joinToString(","),
            store.readMeta(PreKeyManager.META_PENDING_KYBER_PREKEYS),
            "Kyber marker after a refused re-send",
        )
    }

    @Test
    fun `an initial upload retried after a lost response re-sends its last-resort, one-time and Kyber keys`() {
        assertEquals(PreKeyUploadResult.NetworkUnavailable, manager.initialUpload()) // offline: no scripted reply
        val first = puts().single().json()
        transport.requests.clear()
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0)) // no PUT reply again

        assertEquals(PreKeyUploadResult.NetworkUnavailable, manager.refresh())

        val second = puts().single().json()
        val kyberStored = store.loadKyberPreKeys().size
        assertEquals(101, kyberStored, "Kyber records after a retried initial upload (100 + last resort): $kyberStored")
        fun lastResortId(body: JsonObject): Int {
            val lastResort = body.getValue("pqLastResortPreKey").jsonObject
            return lastResort.getValue("keyId").jsonPrimitive.int
        }
        assertEquals(lastResortId(first), lastResortId(second), "last-resort id changed on the retry")
        assertEquals(first.keyIds("oneTimePreKeys"), second.keyIds("oneTimePreKeys"), "one-time ids changed")
        assertEquals(first.keyIds("pqOneTimePreKeys"), second.keyIds("pqOneTimePreKeys"), "Kyber ids changed")

        transport.requests.clear()
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0), "PUT /keys" to ok())
        assertEquals(PreKeyUploadResult.Success, manager.refresh())
        assertEquals(lastResortId(first), lastResortId(puts().single().json()), "last-resort id changed")
        assertNotNull(store.readMeta(PreKeyManager.META_INITIAL_UPLOAD_DONE), "initial_upload_done not set")
        assertEquals(emptyMap<String, String>(), pendingMarkers(), "pending markers left after a success")
    }

    @Test
    fun `a malformed pending marker is ignored and the pools are refilled with fresh keys`() {
        uploaded()
        now = T0 + 2 * HOUR
        store.writeMeta(PreKeyManager.META_PENDING_PREKEYS, "junk")
        store.writeMeta(PreKeyManager.META_PENDING_KYBER_PREKEYS, "0:1,x") // Kyber 1 is the last-resort key
        transport.script("GET /keys/count" to counts(oneTime = 0, pqOneTime = 0), "PUT /keys" to ok())

        assertEquals(PreKeyUploadResult.Success, manager.refresh())

        val body = puts().single().json()
        assertEquals(100, body.keyIds("oneTimePreKeys").size, "one-time keys: ${body.keyIds("oneTimePreKeys").size}")
        assertFalse(1 in body.keyIds("pqOneTimePreKeys"), "a malformed marker re-sent Kyber 1 as a one-time key")
        assertEquals(100, body.keyIds("pqOneTimePreKeys").size, "Kyber keys: ${body.keyIds("pqOneTimePreKeys").size}")
        assertEquals(emptyMap<String, String>(), pendingMarkers(), "pending markers left after a success")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val REGISTRATION_ID = 4242
        const val ALICE_REGISTRATION_ID = 1717
        const val DEVICE_ID = 1

        val BOB = SignalProtocolAddress("bob", DEVICE_ID)
        val ALICE = SignalProtocolAddress("alice", DEVICE_ID)
    }
}
