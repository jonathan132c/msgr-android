package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.OwnDeviceSessions
import app.msgr.core.messaging.SendFailure
import app.msgr.core.registration.HttpMethod
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-11.227-ANDROID (review nit on MSGR-6.17-ANDROID): an own device that never yields a session was re-fetched with
 * GET /keys/{ownAci}/{id} on every group send, as each send's 409 named it again. Now a fetch that answered without a
 * session is remembered until the device-list generation changes; an unanswered (offline) fetch is not, and a
 * successful one never is. A, B and C on real libsignal stores over [FakeRelay] + [FakeGroupServer].
 */
class GroupOwnDeviceCacheTest {
    private val now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)

    private fun createGroup(): String {
        val created = a.manager.create(NAME, "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        val groupId = (created as GroupOutcome.Created).groupId
        b.pump()
        c.pump()
        return groupId
    }

    private fun ownKeyFetches(from: Int = 0): List<FakeRelay.Call> = relay.calls.drop(from).filter {
        it.callerAci == A && it.callerDevice == 1 && it.method == HttpMethod.GET && it.path == "/keys/$A/2"
    }

    /** Records every establish call and answers [answer] without building a session. */
    private class RecordingSessions(
        var answer: SendFailure?,
    ) : OwnDeviceSessions {
        val calls = mutableListOf<Pair<String, Int>>()

        override fun establish(
            ownAci: String,
            deviceId: Int,
        ): SendFailure? = answer.also { calls += ownAci to deviceId }
    }

    private fun senderWith(
        sessions: OwnDeviceSessions,
        generation: () -> Long = { 0L },
    ) = GroupSender(
        a.party.protocol,
        a.groups,
        a.client,
        a.party.sender,
        A,
        logger = a.party.logger,
        ownSessions = sessions,
        listGeneration = generation,
    )

    /** A's device 2, registered with the relay under the account's identity key. */
    private fun linkOwnDevice(): GroupParty {
        val identity = a.party.protocol.identityKeyPair
        return GroupParty(A, relay, clock, deviceId = 2, identity = identity)
    }

    @Test
    fun `an own device whose keys build no session is fetched once across two group sends`() {
        val groupId = createGroup()
        // Registered with an identity that is not A's: the served bundle is refused, so no session ever results.
        GroupParty(A, relay, clock, deviceId = 2)
        val before = relay.calls.size

        val first = a.manager.send(groupId, "one")
        val second = a.manager.send(groupId, "two")

        val fetched = ownKeyFetches(from = before)
        assertEquals(1, fetched.size, "GET /keys/$A/2 across two sends (first=$first, second=$second): $fetched")
    }

    @Test
    fun `a NetworkUnavailable own-key fetch is retried on the next send`() {
        val groupId = createGroup()
        linkOwnDevice()
        val sessions = RecordingSessions(SendFailure.NetworkUnavailable)
        val sender = senderWith(sessions)

        sender.send(groupId, Content.Text(now, "one"), now)
        sender.send(groupId, Content.Text(now, "two"), now)

        assertEquals(listOf(A to 2, A to 2), sessions.calls, "establish calls across two offline sends")
    }

    @Test
    fun `a bumped device-list generation re-asks a cached own device`() {
        val groupId = createGroup()
        linkOwnDevice()
        var generation = 0L
        val sessions = RecordingSessions(SendFailure.UntrustedIdentity)
        val sender = senderWith(sessions) { generation }

        sender.send(groupId, Content.Text(now, "one"), now)
        sender.send(groupId, Content.Text(now, "two"), now)
        assertEquals(listOf(A to 2), sessions.calls, "establish calls within one generation")
        generation++
        sender.send(groupId, Content.Text(now, "three"), now)

        assertEquals(listOf(A to 2, A to 2), sessions.calls, "establish calls after the generation changed")
    }

    @Test
    fun `an own device whose establish succeeds is never negatively cached`() {
        val groupId = createGroup()
        linkOwnDevice()
        // Answers success without a session, so the relay keeps naming device 2: every send must ask again.
        val sessions = RecordingSessions(answer = null)
        val sender = senderWith(sessions)

        sender.send(groupId, Content.Text(now, "one"), now)
        sender.send(groupId, Content.Text(now, "two"), now)

        assertEquals(listOf(A to 2, A to 2), sessions.calls, "establish calls after successes")
    }

    @Test
    fun `an own device repaired on the first send is addressed by the next send with no further key fetch`() {
        val groupId = createGroup()
        linkOwnDevice()
        assertEquals(GroupOutcome.Done, a.manager.send(groupId, "one"), "the repairing send")
        val before = server.batches(groupId).size
        val fetchedBefore = ownKeyFetches().size

        val sent = a.manager.send(groupId, "two")

        val batches = server.batches(groupId).drop(before)
        assertEquals(GroupOutcome.Done, sent, "the second send")
        assertEquals(1, batches.size, "group batches for the second send: ${batches.size}")
        val devices = batches.single().messages.map { it.destinationAci to it.destinationDeviceId }.toSet()
        assertEquals(setOf(A to 2, B to 1, C to 1), devices, "the second send's devices")
        assertEquals(fetchedBefore, ownKeyFetches().size, "GET /keys/$A/2 during the second send")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val NAME = "Tenants Union"
    }
}
