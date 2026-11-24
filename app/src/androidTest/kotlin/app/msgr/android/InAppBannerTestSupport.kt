package app.msgr.android

import android.app.NotificationManager
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.app.NotificationManagerCompat
import app.msgr.android.db.MsgrDb
import app.msgr.android.keys.PreKeySync
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.InAppBannerClock
import app.msgr.android.notify.InAppBannerController
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.notify.PendingOpen
import app.msgr.android.ui.notify.InAppBannerTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.groups.GroupDistribution
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

// Shared pieces of the MSGR-19.1-ANDROID instrumented banner tests: seeded chats with real peers, delivery through the
// fake relay into the app's own decrypt (1:1 and sender-key) and MessageNotifier, the pinned banner clock and the
// banner's nodes.

/**
 * Starts and ends each test with no banner, no notification, nothing pending to open and the banner clock pinned at
 * [time] (moved only by the test), and live delivery out of the foreground — so a system notification would post if
 * the resumed-activity branch were missing.
 */
class InAppBannerRule : ExternalResource() {
    val time = AtomicLong(0L)

    override fun before() {
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(targetContext())
        NotificationManagerCompat.from(targetContext()).cancelAll()
        InAppBannerController.state.dismiss()
        InAppBannerClock.now = { time.get() }
    }

    override fun after() {
        InAppBannerController.state.dismiss()
        InAppBannerClock.now = android.os.SystemClock::uptimeMillis
        LiveDelivery.resetForTest()
        NotificationManagerCompat.from(targetContext()).cancelAll()
        PendingOpen.conversationId.value?.let(PendingOpen::consume)
    }
}

/** A direct chat with [peer] titled [title] (Mara Okafor, Dad), seeded through the DAO before the app launches. */
fun seedDirectChat(
    id: String,
    peer: Peer,
    title: String,
    muted: Boolean = false,
) = seedConversations(
    ConversationRow(id = id, kind = ConversationKind.Direct, peerAci = peer.aci, title = title, muted = muted),
)

/**
 * Serves one ciphertext envelope of [body] from [peer] and drains the mailbox as the socket's or a wake's drain does:
 * decrypted on this device, then handed to MessageNotifier with the activity resumed. Returns when the drain ended,
 * i.e. when the message has been stored and offered.
 */
fun MailboxServer.deliverFrom(
    peer: Peer,
    body: String,
) {
    val (guid, json) = peer.envelope(body)
    enqueue(guid, json)
    drainNow()
}

/**
 * AC1's measurement: serves one ciphertext envelope of [body] from [peer], drains on a worker thread (as the socket's
 * or a wake's drain runs, off the test thread) and waits, bounded, for the banner. Returns the milliseconds from the
 * relay serving the envelope (MailboxServer.servedAt — its arrival on the device) to the first poll that saw the
 * banner composed: fetch, decrypt, store, MessageNotifier, InAppBannerState and the host's composition all inside.
 * The poll sees the banner no earlier than it appeared, so the number is an upper bound on the real latency.
 */
fun MailboxServer.deliverMeasuredFrom(
    peer: Peer,
    body: String,
    compose: ComposeTestRule,
): BannerLatency {
    val (guid, json) = peer.envelope(body)
    val drained = AtomicReference<Result<Any?>>()
    val drainEndedAt = AtomicLong(0L)
    enqueue(guid, json)
    val drainStartedAt = SystemClock.elapsedRealtime()
    val drain =
        thread(name = "in-app-banner-drain") {
            drained.set(runCatching { runBlocking { LiveDelivery.drain(targetContext(), null) } })
            drainEndedAt.set(SystemClock.elapsedRealtime())
        }
    var shownAt = 0L
    compose.waitUntil(ASYNC_TIMEOUT_MS) {
        (compose.bannerCount() > 0).also { shown -> if (shown) shownAt = SystemClock.elapsedRealtime() }
    }
    drain.join(ASYNC_TIMEOUT_MS)
    assertTrue("the drain did not end within $ASYNC_TIMEOUT_MS ms", !drain.isAlive)
    val result = checkNotNull(drained.get()) { "the drain thread ended without a result" }
    assertNotNull("the drain did not run (no runtime?)", result.getOrThrow())
    val arrivedAt = checkNotNull(servedAt[guid]) { "the relay never served the envelope" }
    return BannerLatency(
        servedToShownMs = shownAt - arrivedAt,
        drainStartToServedMs = arrivedAt - drainStartedAt,
        servedToDrainEndMs = drainEndedAt.get() - arrivedAt,
    )
}

/**
 * AC1's numbers, all on SystemClock.elapsedRealtime: [servedToShownMs] is the bound the AC sets (arrival → banner);
 * the other two only locate a slow run — before the relay was asked, or inside the drain.
 */
data class BannerLatency(
    val servedToShownMs: Long,
    val drainStartToServedMs: Long,
    val servedToDrainEndMs: Long,
)

/**
 * Waits, bounded, until the launch's pre-key refresh has ended: its last request (PUT /v1/keys — the seeded device's
 * initial upload is always pending in a fresh msgr.db, so every launch generates the pool) reached the relay, and
 * then the protocol lock it holds, PreKeySync.mutex, is free. Decrypts share that lock (MSGR-3.6-ANDROID), so a
 * message served while the pool is generated waits for it (about 2.7 s on the emulator) — AC1 is measured with the app
 * open and settled, not inside that launch window.
 */
fun MailboxServer.awaitLaunchPreKeyRefresh() {
    val uploaded = awaitReceived { it.startsWith("PUT /v1/keys\n") }
    assertTrue("the launch's pre-key refresh never reached the relay", uploaded)
    runBlocking { withTimeout(ASYNC_TIMEOUT_MS) { PreKeySync.mutex.withLock { } } }
}

/** Drains the mailbox once on the calling thread, as a wake does; asserts a runtime ran it. */
private fun drainNow() {
    val result = runBlocking { LiveDelivery.drain(targetContext(), null) }
    assertNotNull("the drain did not run (no runtime?)", result)
}

/**
 * A group as MSGR-6.1-SERVER holds it, for the fake relay (MSGR-19.1-ANDROID AC3): [admin] (a [Peer]) and this
 * account as its members, its [name] sealed into stateCiphertext under a fresh group key. [route] answers the
 * GET /v1/groups/{id} GroupReceiver asks before adopting a groupKey; [join] and [deliver] then put everything else
 * through the relay as ciphertext — the groupKey and senderKeyDistribution 1:1, the message under the sender key.
 */
class RelayGroup(
    val id: String,
    val name: String,
    val admin: Peer,
) {
    private val key = GroupStateCipher.newKey()
    private val distributionId = GroupDistribution.initialId(id)

    /** MailboxServer's extra route: this group's GET /v1/groups/{id} reply, null for anything else. */
    fun route(request: RecordedRequest): MockResponse? {
        if (request.method != "GET" || request.path != "/v1/groups/$id") return null
        val state = Base64.getEncoder().encodeToString(GroupStateCipher.seal(GroupState(name), key))
        val body =
            """{"id":"$id","revision":$REVISION,"members":[{"aci":"${admin.aci}","role":"admin"},""" +
                """{"aci":"$SERVED_ACI","role":"member"}],"permissions":{"addMembers":"members",""" +
                """"sendMessages":"members","editInfo":"admins","pinMessages":"admins"},""" +
                """"stateCiphertext":"$state","inviteLinkApproval":false}"""
        return MockResponse().setBody(body)
    }

    /**
     * The admin's groupKey and sender key reach this device over [mailbox] and are drained: GroupReceiver checks the
     * key against [route], adopts the group, and processes the SenderKeyDistributionMessage. Asserts the group is on
     * record with both members.
     */
    fun join(mailbox: MailboxServer) {
        listOf(
            admin.envelopeOf(Content.GroupKey(id, key, REVISION)),
            admin.envelopeOf(Content.SenderKeyDistribution(id, admin.senderKeyDistribution(distributionId))),
        ).forEach { (guid, json) -> mailbox.enqueue(guid, json) }
        drainNow()
        val record = runBlocking { msgrDb().let { db -> withContext(MsgrDb.dispatcher) { db.groups.group(id) } } }
        assertEquals(
            "group adopted from the relayed groupKey",
            setOf(admin.aci, SERVED_ACI),
            record?.members?.map { it.aci }?.toSet(),
        )
    }

    /**
     * One group text of [body] from the admin — listing this account in `mentions` when [mentionsSelf] — encrypted
     * under its sender key, served tagged with this group's id and drained: decrypted on this device by GroupCipher,
     * stored by GroupReceiver (which derives MessageRow.mentionsSelf itself) and handed to MessageNotifier.
     */
    fun deliver(
        mailbox: MailboxServer,
        body: String,
        mentionsSelf: Boolean,
    ) {
        val mentions = if (mentionsSelf) listOf(SERVED_ACI) else emptyList()
        val text = Content.Text(System.currentTimeMillis(), body, mentions = mentions)
        val (guid, json) = admin.groupEnvelope(id, distributionId, text)
        mailbox.enqueue(guid, json)
        drainNow()
    }

    private companion object {
        const val REVISION = 1
    }
}

/** Message notifications in the shade right now (the "Messages" channel only). */
fun messageNotifications(): List<String> = targetContext()
    .getSystemService(NotificationManager::class.java)
    .activeNotifications
    .filter { it.notification.channelId == MessageNotifier.CHANNEL_ID }
    .map { it.tag.orEmpty() }

/** How many banner cards are composed. */
fun ComposeTestRule.bannerCount(): Int = onAllNodes(hasTestTag(InAppBannerTags.BANNER)).fetchSemanticsNodes().size

/** Waits (bounded by [timeoutMs]) until a banner is composed. */
fun ComposeTestRule.awaitBanner(timeoutMs: Long = ASYNC_TIMEOUT_MS) {
    waitUntil(timeoutMs) { bannerCount() > 0 }
}

/** Waits (bounded) until no banner is composed. */
fun ComposeTestRule.awaitNoBanner() {
    waitUntil(ASYNC_TIMEOUT_MS) { bannerCount() == 0 }
}

/**
 * Every string the banner's semantics subtree carries, node by node in the UNMERGED tree: text, editable text,
 * content descriptions and state descriptions — so "the text appears nowhere in the banner" is checked property by
 * property, the "Open <name>" description and the live region included.
 */
fun ComposeTestRule.bannerStrings(): List<String> {
    val root = onNodeWithTag(InAppBannerTags.BANNER, useUnmergedTree = true).fetchSemanticsNode()
    val strings = mutableListOf<String>()
    fun walk(node: SemanticsNode) {
        val config = node.config
        config.getOrNull(SemanticsProperties.Text)?.forEach { strings += it.text }
        config.getOrNull(SemanticsProperties.EditableText)?.let { strings += it.text }
        config.getOrNull(SemanticsProperties.ContentDescription)?.let { strings += it }
        config.getOrNull(SemanticsProperties.StateDescription)?.let { strings += it }
        node.children.forEach(::walk)
    }
    walk(root)
    return strings
}

/**
 * The texts the open button announces, in order — title, "now", body — read from its MERGED node: the tile's initials
 * are cleared from semantics (decorative), so they are not among them.
 */
fun ComposeTestRule.bannerTexts(): List<String> = onNodeWithTag(InAppBannerTags.OPEN)
    .fetchSemanticsNode()
    .config
    .getOrNull(SemanticsProperties.Text)
    .orEmpty()
    .map { it.text }

/** Asserts the one banner is titled [title] with body [body] ("now" between them). */
fun ComposeTestRule.assertBanner(
    title: String,
    body: String,
) {
    assertEquals("banners on screen", 1, bannerCount())
    val texts = bannerTexts()
    val now = targetContext().getString(R.string.in_app_banner_now)
    assertEquals("banner title and body: $texts", listOf(title, now, body), texts)
}

/** A body no other test or fixture uses. */
fun uniqueText(prefix: String = "banner"): String = "$prefix-${UUID.randomUUID()}"
