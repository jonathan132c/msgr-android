package app.msgr.android.ui.camera

import android.content.Context
import app.msgr.android.db.MsgrDb
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.LinkedDevices
import app.msgr.android.messaging.Messaging
import app.msgr.android.net.MsgrHttp
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.devices.LinkResult
import app.msgr.core.devices.ProvisioningTarget
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.profile.ContactTitle
import app.msgr.core.safety.SafetyNumberMatch
import app.msgr.core.username.DefaultUsernameClient
import app.msgr.core.username.UsernameResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What comparing a scanned safety-number code with this device's chats showed (MSGR-31.13-ANDROID). */
sealed interface SafetyScan {
    /** The code is the safety number shared with the chat titled [name]. */
    data class Match(
        val name: String,
    ) : SafetyScan

    /** A readable code that matches none of the chats. */
    data object NoMatch : SafetyScan

    /** Not a safety-number code this version reads. */
    data object Unreadable : SafetyScan
}

/**
 * Everything the camera's QR chip looks up or does outside the screen (MSGR-31.13-ANDROID), as replaceable seams like
 * [CameraSessions.factory]: production reads msgr.db, the messaging runtime and the relay; instrumented tests answer
 * them directly, so no network or real key decides an outcome. Naming a chip is LOCAL only — a request is made only
 * after a tap on a msgr code's chip, and never for any other code.
 */
object CameraQrLookups {
    /** A username's display name from this device's contacts (no request); null when no contact has it. */
    val systemContactName: suspend (Context, String) -> String? = ::localContactName

    @Volatile
    var contactName: suspend (Context, String) -> String? = systemContactName

    /**
     * An invite link's group name. Nothing local maps a link id to a group and the relay has no invite preview route
     * (the join reply carries no name; the state is end-to-end encrypted), so production knows none: "Join group".
     */
    val systemGroupName: suspend (Context, String) -> String? = { _, _ -> null }

    @Volatile
    var groupName: suspend (Context, String) -> String? = systemGroupName

    /** The direct conversation id of a scanned username, after the relay's lookup; null when it is not found. */
    val systemOpenUsername: suspend (Context, String) -> String? = ::openUsernameConversation

    @Volatile
    var openUsername: suspend (Context, String) -> String? = systemOpenUsername

    /** Join by invite link (POST /groups/join/{linkId}) through the messaging runtime; null with no runtime. */
    val systemJoinGroup: suspend (Context, String) -> GroupOutcome? = { context, linkId ->
        Messaging.guarded("group_join_failed") { Messaging.get(context)?.groups?.joinByLink(linkId) }
    }

    @Volatile
    var joinGroup: suspend (Context, String) -> GroupOutcome? = systemJoinGroup

    /** Compares a safety-number code with every direct chat's safety number; shows, never writes. */
    val systemMatchSafetyNumber: suspend (Context, String) -> SafetyScan = ::matchSafetyNumber

    @Volatile
    var matchSafetyNumber: suspend (Context, String) -> SafetyScan = systemMatchSafetyNumber

    /** "Link this device" on the confirm sheet: MSGR-7.2's link (POST /devices/link-code, PUT /provisioning). */
    val systemLink: suspend (Context, ProvisioningTarget, String) -> LinkResult? = LinkedDevices::link

    @Volatile
    var link: suspend (Context, ProvisioningTarget, String) -> LinkResult? = systemLink

    /** Back to production (tests call it after replacing any seam). */
    fun reset() {
        contactName = systemContactName
        groupName = systemGroupName
        openUsername = systemOpenUsername
        joinGroup = systemJoinGroup
        matchSafetyNumber = systemMatchSafetyNumber
        link = systemLink
    }
}

private const val TAG = "msgr.camera"

private suspend fun localContactName(
    context: Context,
    username: String,
): String? = Messaging.guarded("camera_qr_name_failed") {
    val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
    db.profiles.contactsAsync().firstOrNull { it.username == username }?.name
}

// detekt InjectDispatcher: the username lookup is one blocking HTTP call, like the New-message sheet's.
@Suppress("InjectDispatcher")
private suspend fun openUsernameConversation(
    context: Context,
    username: String,
): String? = Messaging.guarded("camera_qr_username_failed") {
    val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
    // The contact the chip named (the same lookup as localContactName), compared with the account the relay names.
    val named = db.profiles.contactsAsync().firstOrNull { it.username == username }?.aci
    val client = DefaultUsernameClient(MsgrHttp, MsgrLogger)
    val result = withContext(Dispatchers.IO) { client.resolve(username) }
    val aci = (result as? UsernameResult.Success)?.value ?: return@guarded null
    if (!usernameOpens(named, aci)) {
        MsgrLogger.warn(TAG, "camera_qr_username_moved")
        return@guarded null
    }
    db.profiles.recordUsernameAsync(aci, username)
    db.conversations.createOrOpenDirect(aci)
}

/**
 * Whether a scanned username may open the account the relay resolved it to: always when no local contact holds the
 * username (the chip showed the bare username), otherwise only when that contact IS the resolved account — a username
 * that moved to another account never opens (or remaps to) it under a trusted contact's name.
 */
internal fun usernameOpens(
    namedAci: String?,
    resolvedAci: String,
): Boolean = namedAci == null || namedAci == resolvedAci

private suspend fun matchSafetyNumber(
    context: Context,
    payload: String,
): SafetyScan {
    val scan =
        Messaging.guarded("camera_qr_safety_failed") {
            val runtime = Messaging.get(context) ?: return@guarded null
            // peer aci -> the chat's title, for every direct chat.
            val titles =
                withContext(MsgrDb.dispatcher) { MsgrDb.get(context).conversations.allNow() }
                    .filter { it.kind == ConversationKind.Direct }
                    .mapNotNull { row -> row.peerAci?.let { it to (row.title ?: ContactTitle.UNKNOWN) } }
                    .toMap()
            // One safety number per chat with a key on record, 5200 iterations each, on IO (safetyNumber's own hop);
            // MSGR-11.222-ANDROID: a few chats at once rather than one at a time, the first chat in order that
            // matches winning and the rest cancelled (SafetyNumberMatch.firstOf).
            when (val match = SafetyNumberMatch.firstOf(payload, titles.keys) { runtime.safetyNumber(it)?.number }) {
                is SafetyNumberMatch.Match -> SafetyScan.Match(titles[match.aci] ?: ContactTitle.UNKNOWN)
                SafetyNumberMatch.NoMatch -> SafetyScan.NoMatch
                SafetyNumberMatch.Unreadable -> SafetyScan.Unreadable
            }
        }
    if (scan == null) MsgrLogger.warn(TAG, "camera_qr_safety_unavailable")
    return scan ?: SafetyScan.NoMatch
}
