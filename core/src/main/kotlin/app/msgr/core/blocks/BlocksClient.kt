package app.msgr.core.blocks

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Locale

/**
 * The block list (MSGR-5.6-ANDROID over MSGR-2.5-SERVER), authenticated with the device's Basic credential:
 * PUT /accounts/blocks/{aci} blocks, DELETE unblocks (both 204 and idempotent), GET /accounts/blocks lists
 * `{blocks: [aci, …]}` so every device of the account converges. The relay keeps only this list and silently drops a
 * blocked sender's messages; message requests and reports stay on the device.
 *
 * Blocking — callers run it off the main thread. Never throws: every outcome is a [BlocksResult]. Nothing here logs
 * an aci (who blocks whom is social-graph metadata).
 */
interface BlocksClient {
    /** PUT /accounts/blocks/{[aci]}. */
    fun block(aci: String): BlocksResult<Unit>

    /** DELETE /accounts/blocks/{[aci]}. */
    fun unblock(aci: String): BlocksResult<Unit>

    /** GET /accounts/blocks: every aci this account blocks, lowercase, oldest block first. */
    fun list(): BlocksResult<List<String>>
}

/** Outcome of a block-list call: [Success] or a [BlocksFailure] carrying no aci. */
sealed interface BlocksResult<out T> {
    /** Any 2xx. */
    data class Success<out T>(
        val value: T,
    ) : BlocksResult<T> {
        override fun toString(): String = "Success"
    }
}

/** A failed block-list call. */
sealed interface BlocksFailure : BlocksResult<Nothing> {
    /** No HTTP response arrived. */
    data object NetworkUnavailable : BlocksFailure

    /** 401. */
    data object Unauthorized : BlocksFailure

    /** 409 BLOCK_LIMIT_REACHED: the account already blocks the server's maximum (1,024). */
    data object LimitReached : BlocksFailure

    /** 429. */
    data object RateLimited : BlocksFailure

    /** The aci is not a UUID, so it was never put into a request path. */
    data object InvalidAci : BlocksFailure

    /** A 2xx outside the wire contract. */
    data object InvalidResponse : BlocksFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : BlocksFailure
}

/** [BlocksClient] over any [HttpTransport]. */
class DefaultBlocksClient(
    private val transport: HttpTransport,
) : BlocksClient {
    override fun block(aci: String): BlocksResult<Unit> = target(aci) { path ->
        call(HttpMethod.PUT, path) { BlocksResult.Success(Unit) }
    }

    override fun unblock(aci: String): BlocksResult<Unit> = target(aci) { path ->
        call(HttpMethod.DELETE, path) { BlocksResult.Success(Unit) }
    }

    override fun list(): BlocksResult<List<String>> = call(HttpMethod.GET, BLOCKS_PATH) { response ->
        val reply =
            try {
                BlocksJson.decodeFromString<BlockListResponse>(response.body)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        val acis = reply?.blocks?.takeIf { list -> list.all { ACI.matches(it) } }
        if (acis == null) {
            BlocksFailure.InvalidResponse
        } else {
            BlocksResult.Success(acis.map { it.lowercase(Locale.ROOT) })
        }
    }

    /** Runs [request] on the path of [aci], or refuses an aci that is not one safe UUID path segment. */
    private fun <T> target(
        aci: String,
        request: (String) -> BlocksResult<T>,
    ): BlocksResult<T> = if (ACI.matches(aci)) {
        request("$BLOCKS_PATH/${aci.lowercase(Locale.ROOT)}")
    } else {
        BlocksFailure.InvalidAci
    }

    private fun <T> call(
        method: HttpMethod,
        path: String,
        onSuccess: (HttpResponse) -> BlocksResult<T>,
    ): BlocksResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, jsonBody = null, authenticated = true))
            } catch (_: IOException) {
                return BlocksFailure.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK -> onSuccess(response)
            HTTP_UNAUTHORIZED -> BlocksFailure.Unauthorized
            HTTP_CONFLICT -> BlocksFailure.LimitReached
            HTTP_TOO_MANY_REQUESTS -> BlocksFailure.RateLimited
            else -> BlocksFailure.Rejected(response.status)
        }
    }

    /** Paths and statuses. */
    companion object {
        /** The block list's route, relative to the versioned base. */
        const val BLOCKS_PATH = "/accounts/blocks"

        /** msgr-server's ACI_PATTERN: a UUID, either case (the server lowercases it). */
        val ACI = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

        private val HTTP_OK = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_CONFLICT = 409
        private const val HTTP_TOO_MANY_REQUESTS = 429
    }
}

/** GET /accounts/blocks reply (msgr-server src/accounts/block-routes.ts): `blocks` is the field the server names. */
@Serializable
internal data class BlockListResponse(
    val blocks: List<String>,
) {
    override fun toString(): String = "BlockListResponse(${blocks.size})"
}

/** The block list's JSON: unknown keys ignored, like the rest of the wire models. */
internal val BlocksJson = Json { ignoreUnknownKeys = true }
