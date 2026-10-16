package app.msgr.core.devices

import app.msgr.core.log.Logger
import app.msgr.core.profile.ProfileKey
import org.signal.libsignal.protocol.ecc.ECKeyPair

/**
 * What the phone puts in every envelope besides the link code: read at link time, held only for that link. The holder
 * [close]s it when the link is over (MSGR-11.31), which zeroes this object's private copy of the key pair; the caller's
 * own buffer is the caller's to zero.
 */
class AccountSecrets(
    val aci: String,
    identityKeyPair: ByteArray,
    val profileKey: ProfileKey?,
) : AutoCloseable {
    private val keyPair = identityKeyPair.copyOf()
    private var closed = false

    /** The envelope's secrets for [linkCode]; the caller closes them. Throws IllegalStateException once [close]d. */
    fun withLinkCode(linkCode: String): ProvisioningSecrets {
        check(!closed) { "AccountSecrets used after close" }
        return ProvisioningSecrets(aci, keyPair, linkCode, profileKey)
    }

    /** Zeroes the held key pair; idempotent. */
    override fun close() {
        closed = true
        keyPair.fill(0)
    }

    /** True once every byte of the held key pair is zero — what the MSGR-11.31 tests check, without exposing it. */
    internal fun isZeroed(): Boolean = keyPair.all { it == ZERO }

    override fun toString(): String = "AccountSecrets"

    private companion object {
        const val ZERO: Byte = 0
    }
}

/** Outcome of [DeviceLinker.link]: never an exception, never a secret. */
sealed interface LinkResult {
    /** The relay took the envelope; the new device finishes with PUT /devices/link on its own. */
    data object Linked : LinkResult

    /** POST /devices/link-code answered 409: the account already has five devices. No envelope was sent. */
    data object LimitReached : LinkResult

    /** Any other failure of either call. */
    data class Failed(
        val failure: DevicesFailure,
    ) : LinkResult
}

/**
 * The phone's half of linking (MSGR-7.2-ANDROID): POST /devices/link-code → {linkCode}, then seal
 * [ProvisioningEnvelope] for the scanned [ProvisioningTarget] and PUT /provisioning/{address}. A 409 on the code is
 * [LinkResult.LimitReached] and nothing is provisioned. [ephemeral] and [nonce] are fresh per link unless a test pins
 * them. Blocking; logs event names only — never the address, the code or any key.
 */
class DeviceLinker(
    private val client: DevicesClient,
    private val logger: Logger? = null,
    private val ephemeral: () -> ECKeyPair = ECKeyPair::generate,
    private val nonce: (() -> ByteArray)? = null,
) {
    /** Links the device [target] names, handing it [secrets] (which the caller still owns and closes). */
    // detekt ReturnCount: a guard sequence — each early return is one typed failure of one leg.
    @Suppress("ReturnCount")
    fun link(
        target: ProvisioningTarget,
        secrets: AccountSecrets,
    ): LinkResult {
        val code =
            when (val minted = client.linkCode()) {
                is DevicesResult.Success -> minted.value
                DevicesFailure.LimitReached -> return LinkResult.LimitReached.also { logger?.warn(TAG, "link_limit") }
                is DevicesFailure -> return LinkResult.Failed(minted).also { logger?.warn(TAG, "link_code_failed") }
            }
        // MSGR-11.31: the per-code copy of the key pair is zeroed as soon as the plaintext is built.
        val plaintext = secrets.withLinkCode(code).use(ProvisioningEnvelope::plaintext)
        val body =
            try {
                val pinned = nonce
                if (pinned == null) {
                    ProvisioningEnvelope.seal(target.publicKey, plaintext, ephemeral())
                } else {
                    ProvisioningEnvelope.seal(target.publicKey, plaintext, ephemeral(), pinned())
                }
            } catch (_: IllegalArgumentException) {
                return LinkResult.Failed(DevicesFailure.InvalidRequest).also { logger?.warn(TAG, "link_seal_failed") }
            } finally {
                plaintext.fill(0)
            }
        return when (val sent = client.provision(target.address, body)) {
            is DevicesResult.Success -> LinkResult.Linked.also { logger?.info(TAG, "link_provisioned") }
            is DevicesFailure -> LinkResult.Failed(sent).also { logger?.warn(TAG, "link_provision_failed") }
        }
    }

    private companion object {
        const val TAG = "msgr.devices"
    }
}
