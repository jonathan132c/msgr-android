package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.db.GroupDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.keys.dbHopping
import app.msgr.android.log.MsgrLogger
import app.msgr.android.net.MsgrHttp
import app.msgr.core.content.Content
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupClient
import app.msgr.core.groups.GroupDisband
import app.msgr.core.groups.GroupManager
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupPermission
import app.msgr.core.groups.GroupReceiver
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupSender
import app.msgr.core.groups.GroupStore
import app.msgr.core.groups.GroupWipe
import app.msgr.core.groups.GroupWiper
import app.msgr.core.groups.PermissionLevel
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.GroupInbound
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.OwnDeviceSessions
import app.msgr.core.messaging.StoryInbound
import app.msgr.core.messaging.TypingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.signal.libsignal.protocol.state.SignalProtocolStore

/**
 * Groups for the UI (MSGR-6.2-ANDROID): :core's [GroupManager] wired to msgr.db's [GroupDao], MsgrHttp and the 1:1
 * sender. Every action runs under the ONE protocol lock ([Messaging.protocolWork]) — a group action touches sender keys
 * and 1:1 sessions exactly like a 1:1 send — and each store call hops onto msgr.db's single-writer dispatcher. Every
 * suspend function here is main-safe and returns a [GroupOutcome] value, never throws one.
 */
// detekt TooManyFunctions: one door per Group info action, so screens never hold the manager or the lock themselves.
// LongParameterList: each :core collaborator is built once by groupRuntime and handed in, never rebuilt here.
@Suppress("TooManyFunctions", "LongParameterList")
class GroupRuntime internal constructor(
    private val dao: GroupDao,
    private val manager: GroupManager,
    private val receiver: GroupReceiver,
    private val sender: GroupSender,
    private val wiper: GroupWiper,
    /** MSGR-6.14-ANDROID: uploaded attachments to a group, through [sender]; called under the protocol lock. */
    internal val attachments: GroupAttachments,
    /** MSGR-33.3-ANDROID: the admin's Disband action (DELETE, the groupDisband documents, then [wiper]). */
    private val disbander: GroupDisband,
) {
    /** The group half of receiving, handed to the MessageReceiver. */
    internal val inbound: GroupInbound get() = receiver

    /**
     * MSGR-33.13-ANDROID: THE group-wipe entry point — msgr.db's one transaction, then the group's attachment files and
     * notifications ([AppGroupWiper]) — under the protocol lock, since a wipe deletes sender keys. A confirmed
     * groupDisband, any group-route 404 and the Disband action ([disband], MSGR-33.3-ANDROID) wipe through the same
     * [wiper].
     * Null when the group was not held.
     */
    suspend fun wipe(groupId: String): GroupWipe? = act { wiper.wipe(groupId) }

    /**
     * MSGR-33.13-ANDROID: re-asks GET /groups/{id} for each groupDisband an earlier connect could not confirm;
     * LiveDelivery calls it on every connect, before the mailbox drain. How many groups it wiped.
     */
    suspend fun retryDisbandChecks(): Int = act { receiver.retryPendingDisbands() }

    /**
     * MSGR-22.1-ANDROID: one typing document of [groupId]'s composer, through the same sender-key send path a group
     * message takes ([GroupSender.send]), under the protocol lock. Main-safe; a failure is logged, never thrown.
     */
    suspend fun sendTyping(
        groupId: String,
        content: Content.Typing,
    ) {
        Messaging.guarded("group_typing_send_failed") { act { sender.send(groupId, content, content.timestamp) } }
    }

    /**
     * MSGR-23.8-ANDROID: [story] to [groupId] as ONE sender-key send ([GroupSender.send], which tags every item
     * `story`), under the protocol lock. True when the relay took it; a refusal (not allowed, left, offline) is false.
     */
    suspend fun sendStory(
        groupId: String,
        story: Content.Story,
    ): Boolean = act { sender.send(groupId, story, story.timestamp) } == GroupOutcome.Done

    /** Group [groupId] as stored, re-emitted after every write. */
    fun observe(groupId: String): Flow<GroupRecord?> = dao.observe(groupId)

    /** Creates a group named [name] with [memberAcis]; this account becomes its admin. */
    suspend fun create(
        name: String,
        description: String,
        memberAcis: List<String>,
    ): GroupOutcome = act { manager.create(name, description, memberAcis) }

    /** Sends [body] (mentioning [mentions]) to [groupId]; NotAllowed with no request while pending or admins-only. */
    suspend fun send(
        groupId: String,
        body: String,
        mentions: List<String>,
    ): GroupOutcome = act { manager.send(groupId, body, mentions) }

    /** Sets [permission] to [level] (admins). */
    suspend fun setPermission(
        groupId: String,
        permission: GroupPermission,
        level: PermissionLevel,
    ): GroupOutcome = act { manager.setPermission(groupId, permission, level) }

    /** Invite-link admin approval on or off (admins). */
    suspend fun setInviteLinkApproval(
        groupId: String,
        on: Boolean,
    ): GroupOutcome = act { manager.setInviteLinkApproval(groupId, on) }

    /**
     * The group's screenshot requirement on or off (MSGR-33.9-ANDROID; admins only — a member is refused before any
     * request, a relay 403 is [GroupFailure.NotAllowed] with nothing saved).
     */
    suspend fun setBlockScreenshotters(
        groupId: String,
        on: Boolean,
    ): GroupOutcome = act { manager.setBlockScreenshotters(groupId, on) }

    /** The group's disappearing-message timer, written into the encrypted group state (editInfo). */
    suspend fun setTimer(
        groupId: String,
        seconds: Int,
    ): GroupOutcome = act { manager.setTimer(groupId, seconds) }

    /** Renames the group / changes its description (editInfo). */
    suspend fun editInfo(
        groupId: String,
        name: String,
        description: String,
    ): GroupOutcome = act { manager.editInfo(groupId, name, description) }

    /**
     * Adds [acis] as members (addMembers, MSGR-6.4-ANDROID): one PATCH, the group key to their devices, and one "You
     * added …" row naming them by [names] (aci → short name).
     */
    suspend fun addMembers(
        groupId: String,
        acis: List<String>,
        names: Map<String, String>,
    ): GroupOutcome = act { manager.addMembers(groupId, acis, names) }

    /** Makes [aci] an admin (admins). */
    suspend fun makeAdmin(
        groupId: String,
        aci: String,
    ): GroupOutcome = act { manager.makeAdmin(groupId, aci) }

    /** Removes [aci], rotating the group key and this device's sender key (admins). */
    suspend fun remove(
        groupId: String,
        aci: String,
    ): GroupOutcome = act { manager.remove(groupId, aci) }

    /** Approves pending join [aci] (admins). */
    suspend fun approve(
        groupId: String,
        aci: String,
    ): GroupOutcome = act { manager.approve(groupId, aci) }

    /** Rejects pending join [aci] (admins). */
    suspend fun reject(
        groupId: String,
        aci: String,
    ): GroupOutcome = act { manager.reject(groupId, aci) }

    /** Leaves the group (the self-removing PATCH). */
    suspend fun leave(groupId: String): GroupOutcome = act { manager.leave(groupId) }

    /**
     * Disbands the group (admins, MSGR-33.3-ANDROID): DELETE /groups/{id}; after its 204 one groupDisband 1:1 to every
     * other roster device, this account's linked devices included, then [wipe]'s same entry point. A refusal or no
     * answer sends and deletes nothing.
     */
    suspend fun disband(groupId: String): GroupOutcome = act { disbander.disband(groupId) }

    /** Mints a new invite link (admins); its id is stored on the group. */
    suspend fun createInviteLink(groupId: String): GroupOutcome = act { manager.createInviteLink(groupId) }

    /** Joins by invite link [linkId] (an App Link or msgr://g/ link MainActivity received). */
    suspend fun joinByLink(linkId: String): GroupOutcome = act { manager.joinByLink(linkId) }

    /** Re-reads [groupId] from the relay (the Group info screen on open: pending requests, roles). */
    suspend fun refresh(groupId: String) {
        act { manager.refresh(groupId) }
    }

    private suspend fun <T> act(block: () -> T): T = Messaging.protocolWork(block)
}

/**
 * Builds the group runtime over [db] for [selfAci] (MSGR-6.2-ANDROID), with [protocol], [messages] and [oneToOne] the
 * messaging runtime's own (already hopping) store, message store and 1:1 sender, so a group action shares their lock;
 * [ownSessions] (the same MessageSender) builds sessions with this account's own linked devices (MSGR-6.17-ANDROID);
 * [listGeneration] (OwnDevices.generation, required so no wiring omits it) re-asks a sessionless own device once per
 * GET /devices, not on every group send (MSGR-11.227-ANDROID).
 */
// detekt InjectDispatcher: the device id is a Keystore-backed preference read, which belongs on IO.
@Suppress("InjectDispatcher", "LongParameterList")
internal suspend fun groupRuntime(
    app: Context,
    db: MsgrDb,
    protocol: SignalProtocolStore,
    messages: MessageStore,
    oneToOne: ContentSender,
    ownSessions: OwnDeviceSessions,
    listGeneration: () -> Long,
    selfAci: String,
    clock: () -> Long,
    typing: TypingState,
    stories: StoryInbound? = null,
): GroupRuntime {
    val deviceId = withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).load()?.deviceId } ?: PRIMARY_DEVICE_ID
    val store = dbHopping(GroupStore::class.java, db.groups, MsgrDb.dispatcher)
    // MSGR-33.13-ANDROID: the one wipe, told by the client of every 404 on a held group's own routes.
    val wiper = AppGroupWiper.of(app, store)
    val client = GroupClient(MsgrHttp, MsgrLogger) { wiper.wipe(it) }
    val sender =
        GroupSender(protocol, store, client, oneToOne, selfAci, deviceId, MsgrLogger, ownSessions, listGeneration)
    val manager = GroupManager(store, messages, client, sender, oneToOne, selfAci, clock, logger = MsgrLogger)
    val receiver =
        GroupReceiver(protocol, store, messages, manager, client, selfAci, clock, MsgrLogger, typing, stories, wiper)
    val attachments = GroupAttachments(store, messages, sender, selfAci, clock, MsgrLogger)
    val disbander = GroupDisband(store, client, oneToOne, wiper, selfAci, clock, MsgrLogger)
    return GroupRuntime(db.groups, manager, receiver, sender, wiper, attachments, disbander)
}

private const val PRIMARY_DEVICE_ID = 1
