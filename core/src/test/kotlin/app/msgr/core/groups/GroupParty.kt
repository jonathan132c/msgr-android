package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.TypingState
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * One group member over [FakeRelay] (MSGR-6.2-ANDROID): a [Party] (real libsignal stores, 1:1 sender) plus the group
 * stack wired the way :app wires it — a [GroupManager], a [GroupSender], and a [MessageReceiver] whose group half
 * is a [GroupReceiver]. Mailboxes are pumped explicitly, so nothing waits. A linked device of an account
 * (MSGR-6.4-ANDROID) is another GroupParty with the same aci, its own [deviceId] and the account's [identity].
 */
class GroupParty(
    aci: String,
    private val relay: FakeRelay,
    clock: () -> Long,
    deviceId: Int = 1,
    identity: IdentityKeyPair = IdentityKeyPair.generate(),
) {
    val party = Party(aci, relay, clock, deviceId = deviceId, identity = identity)
    val aci: String get() = party.aci
    val groups = InMemoryGroupStore(party.messages)

    /** MSGR-33.13-ANDROID: the one group wipe, as :app's GroupRuntime wires it into the client and the receiver. */
    val wiper = GroupWiper.of(groups)
    val client = GroupClient(party.http, party.logger) { wiper.wipe(it) }
    val sender =
        GroupSender(
            party.protocol,
            groups,
            client,
            party.sender,
            aci,
            selfDeviceId = deviceId,
            logger = party.logger,
            ownSessions = party.sender,
        )
    val manager =
        GroupManager(groups, party.messages, client, sender, party.sender, aci, clock, logger = party.logger)

    /** The member's shared typing map (MSGR-22.1-ANDROID): 1:1 and group typing both land here. */
    val typing = TypingState(clock)
    val inbound =
        GroupReceiver(
            party.protocol,
            groups,
            party.messages,
            manager,
            client,
            aci,
            clock,
            party.logger,
            typing,
            wiper = wiper,
        )

    /** The device's receive path; MSGR-6.17-ANDROID feeds it through an EnvelopeProcessor. */
    val receiver =
        MessageReceiver(
            party.protocol,
            party.protocol,
            party.messages,
            party.sender,
            typing,
            object : MessagingPrefs {},
            aci,
            clock,
            logger = party.logger,
            groups = inbound,
        )

    /** Processes everything waiting in this device's mailbox, oldest first. */
    fun pump(): List<ReceiveResult> = relay.drain(aci, party.deviceId).map { receiver.process(it) }
}
