package app.msgr.core.groups

import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.TypingState

/**
 * One group member over [FakeRelay] (MSGR-6.2-ANDROID): a [Party] (real libsignal stores, 1:1 sender) plus the group
 * stack wired the way :app wires it — a [GroupManager], a [GroupSender], and a [MessageReceiver] whose group half
 * is a [GroupReceiver]. Mailboxes are pumped explicitly, so nothing waits.
 */
class GroupParty(
    aci: String,
    private val relay: FakeRelay,
    clock: () -> Long,
) {
    val party = Party(aci, relay, clock)
    val aci: String get() = party.aci
    val groups = InMemoryGroupStore(party.messages)
    val client = GroupClient(party.http, party.logger)
    val sender = GroupSender(party.protocol, groups, client, party.sender, aci, logger = party.logger)
    val manager =
        GroupManager(groups, party.messages, client, sender, party.sender, aci, clock, logger = party.logger)
    val inbound = GroupReceiver(party.protocol, groups, party.messages, manager, client, aci, clock, party.logger)
    private val receiver =
        MessageReceiver(
            party.protocol,
            party.protocol,
            party.messages,
            party.sender,
            TypingState(clock),
            object : MessagingPrefs {},
            aci,
            clock,
            logger = party.logger,
            groups = inbound,
        )

    /** Processes everything waiting in this device's mailbox, oldest first. */
    fun pump(): List<ReceiveResult> = relay.drain(aci, party.deviceId).map { receiver.process(it) }
}
