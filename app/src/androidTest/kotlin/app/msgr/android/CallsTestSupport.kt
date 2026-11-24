package app.msgr.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.calls.CallPermissions
import app.msgr.android.calls.CallRuntime
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.core.calls.CallHistoryEntry
import app.msgr.core.calls.CallOutcome
import app.msgr.core.calls.CallRecord
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.CallEndReason
import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.messaging.ReceiveResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.rules.ExternalResource
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet

// Shared pieces of the MSGR-8.7-ANDROID instrumented tests: the seeded call history, the production call runtime, and
// Calls-tab navigation.

/** The Calls tab's fixture peers: two named contacts (titles as ProfileDao resolves them) and their conversations. */
object CallsFixture {
    const val MARA_ACI = "00000000-0000-4000-8000-0000000000b0"
    const val INES_ACI = "00000000-0000-4000-8000-0000000000c0"

    val mara = ConversationRow(id = "mara", peerAci = MARA_ACI, title = "Mara Okafor")
    val ines = ConversationRow(id = "ines", peerAci = INES_ACI, title = "Ines Duarte")

    /** One seeded call: its peer, direction, record and start time. */
    data class Seeded(
        val conversation: ConversationRow,
        val outgoing: Boolean,
        val record: CallRecord,
        val startedAt: Long,
    ) {
        /** The id CallRecord.store gives its row (scoped to the peer since MSGR-11.45-ANDROID). */
        val rowId: String get() = CallRecord.rowId(record, checkNotNull(conversation.peerAci))
    }

    /**
     * Incoming and outgoing, missed, declined, unanswered and completed, voice and video — oldest first, ten minutes
     * apart, starting [base]. Newest first they are: unanswered, outgoing video, incoming voice, declined, missed.
     */
    fun history(base: Long): List<Seeded> = listOf(
        Seeded(mara, false, CallRecord(CallOutcome.Missed, false, callId = "missed"), base),
        Seeded(mara, false, CallRecord(CallOutcome.Declined, true, callId = "declined"), base + TEN_MIN),
        Seeded(ines, false, CallRecord(CallOutcome.Ended, false, 65_000, "in-voice"), base + 2 * TEN_MIN),
        Seeded(mara, true, CallRecord(CallOutcome.Ended, true, 42_000, "out-video"), base + 3 * TEN_MIN),
        Seeded(ines, true, CallRecord(CallOutcome.Unanswered, false, callId = "unanswered"), base + 4 * TEN_MIN),
    )

    private const val TEN_MIN = 600_000L
}

/**
 * Writes [conversations] through the ConversationDao and [calls] through CallRecord.store over the app's own MessageDao
 * — the exact write the call runtime makes when a call ends — so every Flow fires as in production.
 */
fun seedCalls(
    calls: List<CallsFixture.Seeded>,
    vararg conversations: ConversationRow,
) = runBlocking {
    conversations.forEach { conversationDao().upsert(it) }
    withContext(MsgrDb.dispatcher) {
        val messages = MsgrDb.get(targetContext()).messages
        calls.forEach { call ->
            val peer = checkNotNull(call.conversation.peerAci)
            val stored =
                CallRecord.store(messages, peer, SERVED_ACI, call.outgoing, call.record, call.startedAt, call.startedAt)
            checkNotNull(stored) { "seeding ${call.rowId} was refused" }
        }
    }
}

/** msgr.db's call history right now, read on the single-writer dispatcher. */
fun storedCallHistory(): List<CallHistoryEntry> = runBlocking {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages.callHistory(LIMIT) }
}

/** Waits (bounded) for msgr.db's call history to hold at least one row — the effect's own signal, its change Flow. */
fun awaitStoredCallHistory(): List<CallHistoryEntry> = runBlocking {
    val dao = withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages }
    withTimeout(ASYNC_TIMEOUT_MS) { dao.observeCallHistory(LIMIT).first { it.isNotEmpty() } }
}

/** The process-wide production call runtime (the one the call screen and the banner use). */
fun callRuntime(): CallRuntime = runBlocking {
    checkNotNull(Messaging.get(targetContext())) { "no messaging runtime" }.calls
}

/** Delivers [call] from [peer] to [runtime] exactly as MessagingRuntime does after decrypting it. */
fun CallRuntime.receive(
    peer: String,
    call: Content.Call,
) = onSignal(ReceiveResult.CallSignal(peer, call))

/** An incoming voice offer [callId] — rings this device's production runtime with no media engine yet. */
fun callOffer(
    callId: String,
    video: Boolean = false,
): Content.Call = Content.Call(callId, CallMessageType.Offer, sdp = OFFER_SDP, video = video)

/** The peer's hangup of [callId]. */
fun callHangup(callId: String): Content.Call = Content.Call(callId, CallMessageType.Hangup, reason = CallEndReason.Normal)

/**
 * Ends each test with no call left in the runtime and no call notification in the shade: the ringing notification
 * is posted from the runtime's own scope, so one can land after the call it rang for already ended.
 */
class NoCallLeftRule : ExternalResource() {
    override fun after() {
        runCatching { callRuntime().hangup() }
        NotificationManagerCompat.from(targetContext()).cancelAll()
    }
}

/** Grants the call permissions up front, so the call screen never opens the system dialog under test. */
fun grantCallPermissions() {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val pkg = targetContext().packageName
    automation.grantRuntimePermission(pkg, Manifest.permission.RECORD_AUDIO)
    automation.grantRuntimePermission(pkg, Manifest.permission.CAMERA)
}

/**
 * The call permissions as not yet granted, with the system permission dialog answered by the test: CallPermissions
 * reads RECORD_AUDIO and CAMERA as not granted, and every permission request the activity makes is recorded in
 * [requests] and answered — denied, or with [grantOnAsk] really granted first. A real grant cannot be revoked
 * in-process (revoking kills the app), so the "not yet granted" state is CallPermissions' check seam.
 */
class CallPermissionPromptRule : ExternalResource() {
    /** Each request's permissions, in order. */
    val requests: MutableList<List<String>> = CopyOnWriteArrayList()

    /** When true the dialog's answer is Allow: the permissions are granted for real before the result arrives. */
    @Volatile
    var grantOnAsk = false

    private val allowed = CopyOnWriteArraySet<String>()

    override fun before() {
        CallPermissions.check = { context, permission ->
            val held = permission !in CALL_PERMISSIONS || permission in allowed
            held && CallPermissions.system(context, permission)
        }
        ActivityCompat.setPermissionCompatDelegate(
            object : ActivityCompat.PermissionCompatDelegate {
                override fun requestPermissions(
                    activity: Activity,
                    permissions: Array<String>,
                    requestCode: Int,
                ): Boolean {
                    requests += permissions.toList()
                    val grant = grantOnAsk
                    if (grant) permissions.forEach(::grant)
                    val results =
                        IntArray(permissions.size) {
                            if (grant) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
                        }
                    val data =
                        Intent()
                            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSIONS, permissions)
                            .putExtra(RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, results)
                    // Delivered later, as the dialog's result is: never inside the launch that asked.
                    val registry = (activity as ComponentActivity).activityResultRegistry
                    Handler(Looper.getMainLooper()).post { registry.dispatchResult(requestCode, Activity.RESULT_OK, data) }
                    return true
                }

                override fun onActivityResult(
                    activity: Activity,
                    requestCode: Int,
                    resultCode: Int,
                    data: Intent?,
                ): Boolean = false
            },
        )
    }

    override fun after() {
        ActivityCompat.setPermissionCompatDelegate(null)
        CallPermissions.check = CallPermissions.system
    }

    private fun grant(permission: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            targetContext().packageName,
            permission,
        )
        allowed += permission
    }

    private companion object {
        val CALL_PERMISSIONS = setOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
    }
}

/** A node whose test tag starts with [prefix]. */
fun hasTestTagPrefix(prefix: String): SemanticsMatcher = SemanticsMatcher("test tag starts with $prefix") { node ->
    node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
}

/** The tags of every node matching [prefix], top to bottom as laid out. */
fun ComposeTestRule.tagsTopToBottom(prefix: String): List<String> = onAllNodes(hasTestTagPrefix(prefix))
    .fetchSemanticsNodes()
    .sortedBy { it.boundsInRoot.top }
    .map { it.config[SemanticsProperties.TestTag] }

/** From any tab: the Calls tab, awaited by its heading. */
fun ComposeTestRule.openCalls() {
    awaitNode(tabNode("Calls"))
    onNode(tabNode("Calls")).performClick()
    awaitNode(heading("Calls"))
}

private const val LIMIT = 50
private const val OFFER_SDP = "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\na=fingerprint:sha-256 AB:CD\r\n"
