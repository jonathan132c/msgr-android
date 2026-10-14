package app.msgr.core.settings

import app.msgr.core.conversation.formatTimer

/**
 * The Default timer for new chats row's value (MSGR-3.8-ANDROID): "Off" for 0, otherwise the largest whole unit that
 * divides [seconds] exactly ("1 week", "2 days", "8 hours", "5 minutes", "30 seconds"). Pure so the row's text is
 * pinned by a JVM test; since MSGR-5.2-ANDROID it is the Timer screen's own label rule, [formatTimer].
 */
fun defaultTimerLabel(seconds: Long): String = formatTimer(seconds)
