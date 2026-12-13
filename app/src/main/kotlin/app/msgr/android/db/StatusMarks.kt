package app.msgr.android.db

import app.msgr.core.messaging.MessageStatus

/** The statuses ChatListFormat.statusMark draws on a chat-list row; no other status changes the row. */
private val CHAT_LIST_MARKS = setOf(MessageStatus.Sending, MessageStatus.Failed)

/**
 * Whether a status change from [previous] to [next] can change the chat list's status mark (MSGR-31.19-ANDROID):
 * ChatListFormat.statusMark draws only Sending and Failed, so a Sent -> Delivered -> Read receipt never re-reads
 * the conversations, whose query carries a last-status subquery per row. Split out of MessageDao.kt for the
 * file-size cap.
 */
internal fun marksChatList(
    previous: MessageStatus?,
    next: MessageStatus,
): Boolean = previous in CHAT_LIST_MARKS || next in CHAT_LIST_MARKS
