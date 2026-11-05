package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.devices.DefaultDevicesClient
import app.msgr.core.devices.OwnDevices
import app.msgr.core.profile.InMemoryNicknameStore
import app.msgr.core.profile.Nicknames
import app.msgr.core.profile.StoredNickname
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.signal.libsignal.protocol.IdentityKeyPair

/**
 * MSGR-18.4-ANDROID AC6: one capturing logger wired into every component a nickname passes through — the save rule,
 * the sender's sync fan-out, the linked device's receiver and its store — across a save, a refused and an unchanged
 * save, a stale incoming change, and a removal. Every captured line is searched: the nickname never appears, nor the
 * peer it names; the logger receives event names only.
 */
class NicknameLoggingTest {
    private var now = T
    private val clock = { now }
    private val relay = FakeRelay()
    private val log = RecordingLogger()
    private val ownIdentity = IdentityKeyPair.generate()
    private val phone = Party(OWN, relay, clock, deviceId = 1, identity = ownIdentity, logger = log)
    private val tablet = Party(OWN, relay, clock, deviceId = 2, identity = ownIdentity, logger = log)
    private val ownDevices = OwnDevices(DefaultDevicesClient(phone.http)).also { it.refresh() }
    private val sender =
        MessageSender(phone.protocol, phone.http, log, selfSync = SelfSync(OWN, 1, ownDevices::deviceIds))
    private val nicknames = Nicknames(InMemoryNicknameStore(), { sender.syncNickname(it) }, clock, log)

    @Test
    fun `saving and removing a nickname never puts it or the peer into the log`() {
        nicknames.save(MARA, NICKNAME)
        tablet.pump()
        nicknames.save(MARA, " $NICKNAME ")
        nicknames.save(MARA, "x".repeat(40))
        now += 60_000
        nicknames.remove(MARA)
        tablet.pump()
        // A stale change from the past is ignored on the tablet — its event is logged, its content is not.
        tablet.receiver.process(staleFromPhone())

        assertEquals(StoredNickname("", now), tablet.nicknames.nickname(MARA), "the tablet applied both changes")
        assertTrue(log.lines.any { "nickname_sync_applied" in it }, "the receive path logged nothing: ${log.lines}")
        assertTrue(log.lines.any { "nickname_saved" in it }, "the save path logged nothing: ${log.lines}")
        log.lines.forEach { line ->
            assertTrue(NICKNAME !in line, "a log line carries the nickname: '$line'")
            assertTrue(MARA !in line, "a log line carries the peer: '$line'")
        }
    }

    @Test
    fun `the document's toString carries neither the nickname nor the peer`() {
        val printed = "${Content.NicknameSync(T, MARA, NICKNAME)} ${StoredNickname(NICKNAME, T)}"

        assertTrue(NICKNAME !in printed && MARA !in printed, "printed '$printed'")
    }

    /** The phone's older set, re-sent after the removal: one more sync envelope the tablet must ignore. */
    private fun staleFromPhone(): IncomingEnvelope {
        sender.syncNickname(Content.NicknameSync(T, MARA, NICKNAME))
        return relay.drain(OWN, 2).single()
    }

    private companion object {
        const val T = 1_767_225_600_000L
        const val OWN = "00000000-0000-4000-8000-0000000000c1"
        const val MARA = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
        const val NICKNAME = "Mars"
    }
}
