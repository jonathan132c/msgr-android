package app.msgr.core.calls

import app.msgr.core.settings.Settings
import kotlinx.coroutines.flow.first

/** Which ICE candidates a call may use (MSGR-8.2-ANDROID): WebRTC's iceTransportsType. */
enum class IceTransportPolicy {
    /** Only TURN relay candidates: the peer never learns this device's IP address. */
    Relay,

    /** Host, server-reflexive and relay candidates: the most direct path wins. */
    All,
}

/**
 * The ICE configuration one call starts with (MSGR-8.2-ANDROID): a plain :core value that :app maps onto libwebrtc's
 * RTCConfiguration — one ICE server with every TURN [uris] entry and the [username] / [password] — so the relay rule
 * is unit-tested on the JVM. toString prints neither credential.
 */
data class IceConfig(
    val transportPolicy: IceTransportPolicy,
    val uris: List<String>,
    val username: String,
    val password: String,
) {
    /** True when "Always relay calls" forced relay-only candidates: the call screen reads "Encrypted · relayed". */
    val relayed: Boolean get() = transportPolicy == IceTransportPolicy.Relay

    override fun toString(): String = "IceConfig(transportPolicy=$transportPolicy, uris=${uris.size})"

    /** Building one from the setting and the TURN credentials. */
    companion object {
        /** [credentials]' URIs and secrets; RELAY when [alwaysRelay] (always_relay_calls), else ALL. */
        fun of(
            credentials: TurnCredentials,
            alwaysRelay: Boolean,
        ): IceConfig = IceConfig(
            transportPolicy = if (alwaysRelay) IceTransportPolicy.Relay else IceTransportPolicy.All,
            uris = credentials.uris,
            username = credentials.username,
            password = credentials.password,
        )
    }
}

/** Outcome of [CallIce.forCall]: the config, or why TURN credentials could not be had. */
sealed interface IceConfigResult {
    /** Ready to start a call with [config]. */
    data class Ready(
        val config: IceConfig,
    ) : IceConfigResult

    /** No credentials: the call cannot start ([failure] says why). */
    data class Unavailable(
        val failure: TurnFailure,
    ) : IceConfigResult
}

/**
 * Builds each call's [IceConfig] (MSGR-8.2-ANDROID): always_relay_calls read once from [settings] at call start (the
 * setting, its Privacy toggle and its storage are MSGR-3.8-ANDROID's; nothing here writes it), and the TURN
 * credentials from [turn], cached until ttl − 60 s. Blocking on the network — callers run it on IO.
 */
class CallIce(
    private val turn: TurnClient,
    private val settings: Settings,
) {
    /** The ICE config for a call starting now. */
    suspend fun forCall(): IceConfigResult {
        val alwaysRelay = settings.alwaysRelayCalls.first()
        return when (val result = turn.credentials()) {
            is TurnResult.Success -> IceConfigResult.Ready(IceConfig.of(result.credentials, alwaysRelay))
            is TurnFailure -> IceConfigResult.Unavailable(result)
        }
    }
}
