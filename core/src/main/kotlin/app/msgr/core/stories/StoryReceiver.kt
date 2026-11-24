package app.msgr.core.stories

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.content.Content
import app.msgr.core.groups.GroupStatus
import app.msgr.core.groups.GroupStore
import app.msgr.core.log.Logger
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoryInbound
import app.msgr.core.messaging.StoryRefusal

/**
 * The story acceptance gate (MSGR-23.2-ANDROID), the ONE rule both receive paths call (1:1 MessageReceiver and the
 * group envelope path of GroupReceiver). A story is stored only when, in order:
 *
 * 1. Privacy's Stories switch is on ([enabled], read LIVE on every story — never a cached first read);
 * 2. its document names no group and [MessageStore.findDirectConversation] holds an accepted (not a request),
 *    unblocked direct conversation with the author — or it names a group ([Content.Story.groupId], the DOCUMENT's,
 *    not the envelope's fan-out tag) that [groups] holds, has not left, and lists the author as an active member;
 * 3. it has not already expired (min(timestamp, received) + 24 h at or before [now]);
 * 4. no story with the same (author_aci, timestamp) is stored;
 * 5. the switch still reads on once the row is in (MSGR-11.156-ANDROID): a flip during the insert deletes that one
 *    row again and refuses it as [StoryRefusal.SettingOff], so a story never outlives the explicit clear.
 *
 * Anything else is [ReceiveResult.StoryDropped]: the EnvelopeProcessor acknowledges it, nothing is stored, and only
 * the refusal's event name is logged — never content. A blocked author never reaches here: MessageReceiver drops its
 * envelope before decrypting.
 */
class StoryReceiver(
    private val store: StoryStore,
    private val messages: MessageStore,
    private val groups: GroupStore?,
    private val enabled: () -> Boolean,
    private val logger: Logger? = null,
) : StoryInbound {
    override fun onStory(
        sourceAci: String,
        story: Content.Story,
        now: Long,
    ): ReceiveResult {
        val stored = StoredStory.of(sourceAci, story, now)
        val refusal =
            when {
                !enabled() -> StoryRefusal.SettingOff
                story.groupId != null && !isGroupMember(stored.groupId.orEmpty(), sourceAci) ->
                    StoryRefusal.NotGroupMember
                story.groupId == null && !isAccepted(sourceAci) -> StoryRefusal.NotAccepted
                !StoryRules.isLive(stored, now) -> StoryRefusal.Expired
                !store.insert(stored) -> StoryRefusal.Duplicate
                else -> null
            }
        // MSGR-11.156-ANDROID: the switch may have turned off between the check above and the insert (Privacy's
        // clear then ran before this row existed), so it is read once more now the row is in, and an off takes it
        // back out. Together with Privacy's second clear once the followed value reads off, no story outlives the off.
        val settled = refusal ?: StoryRefusal.SettingOff.takeIf { !enabled() }
        if (settled != null) {
            if (refusal == null) store.delete(stored.authorAci, stored.timestamp)
            logger?.info(TAG, settled.event)
            return ReceiveResult.StoryDropped(settled)
        }
        logger?.info(TAG, "story_stored")
        return ReceiveResult.StoryStored(sourceAci, story.timestamp)
    }

    /** An accepted, unblocked direct conversation with [aci] — Note to Self and groups never count. */
    private fun isAccepted(aci: String): Boolean {
        val conversation = messages.findDirectConversation(aci) ?: return false
        return conversation.kind == ConversationKind.Direct && !conversation.request && !conversation.blocked
    }

    /** [aci] is an active member of group [groupId] on record, which this device has not left. */
    private fun isGroupMember(
        groupId: String,
        aci: String,
    ): Boolean {
        val record = groups?.group(groupId) ?: return false
        return record.status != GroupStatus.Left && record.roleOf(aci)?.isActive == true
    }

    private companion object {
        const val TAG = "msgr.stories"
    }
}
