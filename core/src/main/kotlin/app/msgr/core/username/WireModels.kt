package app.msgr.core.username

import kotlinx.serialization.Serializable

// The username wire contract (MSGR-2.1-SERVER, msgr-server src/accounts/username-routes.ts). Field names are the
// server's JSON keys and must never be renamed; the request bodies are additionalProperties: false.

/** PUT /accounts/username/reserve body; [nickname] has already passed UsernameRules.checkNickname (case-folded). */
@Serializable
internal data class ReserveUsernameRequest(
    val nickname: String,
)

/** PUT /accounts/username/reserve reply: the assigned `nickname.NN` and the token that confirms it. */
@Serializable
internal data class ReserveUsernameResponse(
    val username: String,
    val reservationToken: String,
)

/** PUT /accounts/username/confirm body. */
@Serializable
internal data class ConfirmUsernameRequest(
    val reservationToken: String,
)

/** GET /accounts/username/{hash} reply: the account that holds the username. */
@Serializable
internal data class ResolveUsernameResponse(
    val aci: String,
)
