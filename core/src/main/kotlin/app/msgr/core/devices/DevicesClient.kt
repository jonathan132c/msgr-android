package app.msgr.core.devices

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * One device of this account as GET /devices lists it (msgr-server src/devices/routes.ts): [id] (1 is the primary —
 * this phone), the [name] the device linked with (null when it gave none), and [created] / [lastSeen] in epoch ms.
 * toString prints no name.
 */
data class LinkedDevice(
    val id: Int,
    val name: String?,
    val created: Long,
    val lastSeen: Long,
) {
    /** True for device 1, the phone the account registered on: it is never unlinked from here. */
    val primary: Boolean get() = id == PRIMARY_DEVICE_ID

    override fun toString(): String = "LinkedDevice(id=$id)"

    /** The primary device's id and the account's device cap (msgr-server MAX_DEVICES). */
    companion object {
        /** The phone the account registered on. */
        const val PRIMARY_DEVICE_ID = 1

        /** At most this many devices per account, the primary included. */
        const val MAX_DEVICES = 5
    }
}

/** Outcome of a linked-devices call: [Success] or a [DevicesFailure]. Never an exception. */
sealed interface DevicesResult<out T> {
    /** Any 2xx inside the wire contract. */
    data class Success<out T>(
        val value: T,
    ) : DevicesResult<T> {
        override fun toString(): String = "Success"
    }
}

/** A failed linked-devices call; carries no address, code or name. */
sealed interface DevicesFailure : DevicesResult<Nothing> {
    /** No HTTP response arrived. */
    data object NetworkUnavailable : DevicesFailure

    /** 401. */
    data object Unauthorized : DevicesFailure

    /** 403: only the primary device may list devices, mint a link code or unlink another device. */
    data object NotPrimary : DevicesFailure

    /** 409: the account already has [LinkedDevice.MAX_DEVICES] devices. */
    data object LimitReached : DevicesFailure

    /** 404: no such device, or no provisioning socket waits at that address (it expired or closed). */
    data object NotFound : DevicesFailure

    /** 429. */
    data object RateLimited : DevicesFailure

    /** Refused before any request: a device id or address that is not one safe path segment, or a body over 16 KiB. */
    data object InvalidRequest : DevicesFailure

    /** A 2xx outside the wire contract. */
    data object InvalidResponse : DevicesFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : DevicesFailure
}

/**
 * The linked-devices routes (MSGR-7.2-ANDROID over MSGR-7.1-SERVER), each authenticated with the device's Basic
 * credential: GET /devices, DELETE /devices/{id}, POST /devices/link-code and PUT /provisioning/{address}. Blocking —
 * callers run it off the main thread. Never throws and never logs (an address or link code must not reach a log).
 */
interface DevicesClient {
    /** GET /devices: every device of this account, ordered by id. */
    fun list(): DevicesResult<List<LinkedDevice>>

    /** DELETE /devices/{[deviceId]}; the primary (and any id below it) is refused without a request. */
    fun unlink(deviceId: Int): DevicesResult<Unit>

    /** POST /devices/link-code: a fresh one-time code the new device links with. */
    fun linkCode(): DevicesResult<String>

    /** PUT /provisioning/{[address]} with [body], relayed to the new device's provisioning socket. */
    fun provision(
        address: String,
        body: ProvisioningBody,
    ): DevicesResult<Unit>
}

/** [DevicesClient] over any [HttpTransport]. */
class DefaultDevicesClient(
    private val transport: HttpTransport,
) : DevicesClient {
    override fun list(): DevicesResult<List<LinkedDevice>> = call(HttpMethod.GET, DEVICES_PATH, null) { response ->
        val devices = decode<DeviceListResponse>(response)?.devices?.takeIf { list -> list.all { it.deviceId > 0 } }
        if (devices == null) {
            DevicesFailure.InvalidResponse
        } else {
            val linked = devices.map { LinkedDevice(it.deviceId, it.name, it.created, it.lastSeen) }
            DevicesResult.Success(linked.sortedBy { it.id })
        }
    }

    override fun unlink(deviceId: Int): DevicesResult<Unit> = if (deviceId <= LinkedDevice.PRIMARY_DEVICE_ID) {
        DevicesFailure.InvalidRequest
    } else {
        call(HttpMethod.DELETE, "$DEVICES_PATH/$deviceId", null) { DevicesResult.Success(Unit) }
    }

    // POST with "{}": the server's route takes no body, and an empty body with a JSON content type is a 400 there.
    override fun linkCode(): DevicesResult<String> = call(HttpMethod.POST, LINK_CODE_PATH, EMPTY_OBJECT) { response ->
        val code = decode<LinkCodeResponse>(response)?.linkCode?.takeIf { SAFE_SEGMENT.matches(it) }
        if (code == null) DevicesFailure.InvalidResponse else DevicesResult.Success(code)
    }

    override fun provision(
        address: String,
        body: ProvisioningBody,
    ): DevicesResult<Unit> {
        val json = body.json()
        val tooLarge = json.toByteArray(Charsets.UTF_8).size > ProvisioningEnvelope.MAX_BODY_BYTES
        if (!SAFE_SEGMENT.matches(address) || tooLarge) return DevicesFailure.InvalidRequest
        return call(HttpMethod.PUT, "$PROVISIONING_PATH/$address", json) { DevicesResult.Success(Unit) }
    }

    private inline fun <reified T> decode(response: HttpResponse): T? = try {
        DevicesJson.decodeFromString<T>(response.body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun <T> call(
        method: HttpMethod,
        path: String,
        body: String?,
        onSuccess: (HttpResponse) -> DevicesResult<T>,
    ): DevicesResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, body, authenticated = true))
            } catch (_: IOException) {
                return DevicesFailure.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK -> onSuccess(response)
            HTTP_UNAUTHORIZED -> DevicesFailure.Unauthorized
            HTTP_FORBIDDEN -> DevicesFailure.NotPrimary
            HTTP_NOT_FOUND -> DevicesFailure.NotFound
            HTTP_CONFLICT -> DevicesFailure.LimitReached
            HTTP_TOO_MANY_REQUESTS -> DevicesFailure.RateLimited
            else -> DevicesFailure.Rejected(response.status)
        }
    }

    /** The routes, relative to the versioned base (the transport prepends `/v1`). */
    companion object {
        /** GET lists, DELETE /devices/{id} unlinks. */
        const val DEVICES_PATH = "/devices"

        /** POST mints a link code. */
        const val LINK_CODE_PATH = "/devices/link-code"

        /** PUT /provisioning/{address} relays the envelope. */
        const val PROVISIONING_PATH = "/provisioning"

        private const val EMPTY_OBJECT = "{}"

        /** One URL path segment: msgr-server's provisioning addresses and link codes are base64url. */
        private val SAFE_SEGMENT = Regex("[A-Za-z0-9_-]{1,128}")

        private val HTTP_OK = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_TOO_MANY_REQUESTS = 429
    }
}

/** GET /devices reply: `devices` is the field msgr-server names. */
@Serializable
internal data class DeviceListResponse(
    val devices: List<DeviceRecord>,
) {
    override fun toString(): String = "DeviceListResponse(${devices.size})"
}

/** One listed device; the field names are msgr-server's and must never be renamed. */
@Serializable
internal data class DeviceRecord(
    val deviceId: Int,
    val name: String? = null,
    val created: Long,
    val lastSeen: Long,
) {
    override fun toString(): String = "DeviceRecord(deviceId=$deviceId)"
}

/** POST /devices/link-code reply. */
@Serializable
internal data class LinkCodeResponse(
    val linkCode: String,
) {
    override fun toString(): String = "LinkCodeResponse"
}

/** The linked-devices JSON: unknown keys ignored, so an error envelope's or a newer server's extra keys never fail. */
internal val DevicesJson = Json { ignoreUnknownKeys = true }
