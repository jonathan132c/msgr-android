package app.msgr.core.discovery

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * msgr-server's discovery routes in memory (MSGR-2.3-SERVER's rules): accounts registered with a number, the pepper,
 * a lookup that honours each account's discoverability flag (opted-out accounts never match), the 2-per-sliding-window
 * limit with its {error, retryAfter} 429, and the 1,000-hash cap. Hashes are computed here independently of
 * [NumberHasher], with the pepper's UTF-8 bytes as the key, as the server does. Every request is recorded.
 */
class FakeDiscoveryServer(
    private val clock: () -> Long,
    private val lookupsPerWindow: Int = 2,
    private val windowMs: Long = 60_000,
) {
    /** One recorded request and who sent it. */
    data class Call(
        val callerAci: String,
        val request: HttpRequest,
        val at: Long,
        var status: Int = 0,
    )

    val calls = mutableListOf<Call>()
    private val numbers = mutableMapOf<String, String>()
    private val discoverable = mutableMapOf<String, Boolean>()
    private val lookups = mutableMapOf<String, MutableList<Long>>()

    /** Registers [aci] with [e164]; discoverable by default, like the server. */
    fun register(
        aci: String,
        e164: String,
    ) {
        numbers[aci] = e164
        discoverable[aci] = true
    }

    /** The hash the server stores for [e164]. */
    fun hashOf(e164: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(PEPPER.toByteArray(), "HmacSHA256")) }
        return Base64.getEncoder().encodeToString(mac.doFinal(e164.toByteArray()))
    }

    /** The msgr API as account [callerAci] sees it. */
    fun transport(callerAci: String): HttpTransport = object : HttpTransport {
        override fun execute(request: HttpRequest): HttpResponse {
            val call = Call(callerAci, request, clock())
            calls += call
            return handle(callerAci, request).also { call.status = it.status }
        }
    }

    /** The POST /discovery/numbers calls only. */
    val lookupCalls: List<Call> get() = calls.filter { it.request.path == "/discovery/numbers" }

    private fun handle(
        caller: String,
        request: HttpRequest,
    ): HttpResponse = when {
        request.method == HttpMethod.GET && request.path == "/discovery/pepper" ->
            HttpResponse(200, """{"pepper":"${Base64.getEncoder().encodeToString(PEPPER.toByteArray())}"}""")
        request.method == HttpMethod.PUT && request.path == "/accounts/discoverability" -> {
            val body = Json.parseToJsonElement(checkNotNull(request.jsonBody)) as JsonObject
            val flag = body["byNumber"] as? JsonPrimitive
            val boolean = flag != null && !flag.isString && flag.content in setOf("true", "false")
            if (body.keys != setOf("byNumber") || flag == null || !boolean) {
                HttpResponse(400, """{"error":{"code":"VALIDATION_FAILED"}}""")
            } else {
                discoverable[caller] = flag.boolean
                HttpResponse(204, "")
            }
        }
        request.method == HttpMethod.POST && request.path == "/discovery/numbers" -> lookup(caller, request)
        else -> HttpResponse(404, "{}")
    }

    // detekt ReturnCount: the server's own guard order — a 400, then a 429, then the answer.
    @Suppress("ReturnCount")
    private fun lookup(
        caller: String,
        request: HttpRequest,
    ): HttpResponse {
        val hashes =
            ((Json.parseToJsonElement(checkNotNull(request.jsonBody)) as JsonObject)["hashes"] as JsonArray)
                .map { it.jsonPrimitive.content }
        if (hashes.isEmpty() || hashes.size > 1_000) {
            return HttpResponse(400, """{"error":{"code":"VALIDATION_FAILED"}}""")
        }
        val now = clock()
        val window = lookups.getOrPut(caller) { mutableListOf() }.apply { removeAll { it <= now - windowMs } }
        if (window.size >= lookupsPerWindow) {
            val retryAfter = maxOf(1, (window.first() + windowMs - now + 999) / 1000)
            return HttpResponse(429, """{"error":{"code":"RATE_LIMITED"},"retryAfter":$retryAfter}""")
        }
        window += now
        val wanted = hashes.toSet()
        val matches =
            numbers
                .filter { (aci, e164) -> discoverable[aci] == true && hashOf(e164) in wanted }
                .map { (aci, e164) -> """{"numberHash":"${hashOf(e164)}","aci":"$aci"}""" }
        return HttpResponse(200, """{"matches":[${matches.joinToString(",")}]}""")
    }

    private companion object {
        const val PEPPER = "test-pepper"
    }
}
