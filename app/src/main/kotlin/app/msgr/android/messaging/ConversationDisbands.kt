package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.net.MsgrHttp
import app.msgr.android.notify.MessageNotifier
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupStatus
import app.msgr.core.messaging.MessageRow
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID

private const val PATH = "/conversation-disbands"
private const val OK = 200
private const val NO_CONTENT = 204

internal fun deleteGroupOnRelay(group: String, transport: HttpTransport): Boolean {
    // Earlier relays delete the group but cannot queue the recipient events.
    val pending = transport.execute(HttpRequest(HttpMethod.GET, PATH, null, authenticated = true))
    if (pending.status != OK) return false
    val deleted = transport.execute(HttpRequest(HttpMethod.DELETE, "/groups/$group", null, authenticated = true))
    return deleted.status == NO_CONTENT
}

/** Acknowledges each relay event only after applying it on the device. */
internal object ConversationDisbands {
    private const val PAGE_SIZE = 100

    private val syncing = Mutex()

    suspend fun sync(app: Context, runtime: MessagingRuntime) {
        Messaging.guarded("conversation_disband_sync_failed") {
            syncing.withLock { syncPending(app, runtime) }
        }
    }

    private suspend fun syncPending(app: Context, runtime: MessagingRuntime) {
        while (true) {
            val response = Messaging.storeWork { request(HttpMethod.GET, PATH) }
            if (response.status != OK) return
            val events = JSONObject(response.body).getJSONArray("events")
            for (i in 0 until events.length()) {
                val event = decode(events.getJSONObject(i))
                when (event.kind) {
                    "group" -> runtime.groups.wipe(event.target)
                    "direct" -> applyDirect(app, runtime, event)
                }
                if (!acknowledge(event)) return
            }
            if (events.length() < PAGE_SIZE) break
        }
    }

    suspend fun disband(app: Context, runtime: MessagingRuntime, row: ConversationRow): Boolean = when (row.kind) {
        ConversationKind.Group -> disbandGroup(runtime, row.id)
        ConversationKind.Direct -> row.peerAci?.let { peer ->
            val body = JSONObject().put("peer", peer).toString()
            val response = Messaging.storeWork { request(HttpMethod.POST, "$PATH/direct", body) }
            if (response.status != OK) return@let false
            val event = decode(JSONObject(response.body))
            if (event.kind != "direct" || event.target != peer.lowercase()) return@let false
            applyDirect(app, runtime, event)
            // The wipe is already committed. An unanswered ack is retried on the next sync.
            Messaging.guarded("conversation_disband_ack_failed") { acknowledge(event) }
            true
        } ?: false
        ConversationKind.Self -> false
    }

    private suspend fun disbandGroup(runtime: MessagingRuntime, group: String): Boolean {
        val record = runtime.groups.observe(group).first()
        if (record?.status != GroupStatus.Active || record.roleOf(runtime.selfAci) != GroupRole.Admin) return false
        val deleted = Messaging.storeWork { deleteGroupOnRelay(group, MsgrHttp) }
        if (deleted) runtime.groups.wipe(group)
        return deleted
    }

    suspend fun deleteLocal(app: Context, runtime: MessagingRuntime, id: String) {
        Messaging.protocolWork {
            val removed = runBlocking { runtime.db.conversationDeletion.local(id) }
            cleanFiles(app, removed)
            MessageNotifier.cancel(app, id)
        }
    }

    private suspend fun applyDirect(app: Context, runtime: MessagingRuntime, event: Event) {
        Messaging.protocolWork {
            val removed = runBlocking { runtime.db.conversationDeletion.direct(event.target, event.cutoff) }
            cleanFiles(app, removed)
            removed.firstOrNull()?.let { MessageNotifier.cancel(app, it.conversationId) }
        }
    }

    private fun cleanFiles(app: Context, removed: List<MessageRow>) {
        val store = EncryptedAttachmentStore(app)
        removed.forEach { row ->
            store.deleteMessage(row.id)
            row.attachments.mapNotNull { it.outboxFile }.forEach(store::deleteOutboxFile)
        }
    }

    private suspend fun acknowledge(event: Event): Boolean = Messaging.storeWork {
        request(HttpMethod.DELETE, "$PATH/${event.id}").status == NO_CONTENT
    }

    private fun request(method: HttpMethod, path: String, body: String? = null) = MsgrHttp.execute(
        HttpRequest(method, path, body, authenticated = true),
    )

    private data class Event(val id: String, val kind: String, val target: String, val cutoff: Long)

    private fun decode(value: JSONObject): Event {
        fun uuid(key: String): String = value.getString(key).also { require(UUID.fromString(it).toString() == it) }
        val kind = value.getString("kind").also { require(it == "direct" || it == "group") }
        return Event(uuid("id"), kind, uuid("target"), value.getLong("cutoff").also { require(it >= 0) })
    }
}
