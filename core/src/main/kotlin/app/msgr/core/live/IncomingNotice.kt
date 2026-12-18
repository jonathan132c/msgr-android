package app.msgr.core.live

/**
 * What a new-message notification may show (MSGR-3.7-ANDROID). Pure so the app-lock and preview rules are JVM-tested;
 * :app maps [Generic] to its localized "msgr" / "New message" resources.
 */
sealed interface IncomingNotice {
    /** The sender's name as the title and the decrypted body as the text. */
    data class Detailed(
        val title: String,
        val text: String,
    ) : IncomingNotice {
        /** Never prints the sender or the body. */
        override fun toString(): String = "Detailed"
    }

    /** The private version: no sender, no body — just "New message". */
    data object Generic : IncomingNotice

    /** The notice rule. */
    companion object {
        /**
         * The notice for a message from [senderTitle] reading [body]: [Generic] whenever [appLock] is on (MSGR-3.8:
         * a locked app shows nothing of the conversation), whenever [previews] is off (MSGR-3.11-ANDROID: the
         * notification_previews setting), and whenever the message has no text to show (MSGR-3.11-ANDROID: an
         * attachment or other body-less message never posts an empty detailed notification), and whenever the chat is
         * [locked] on this phone (MSGR-33.9-ANDROID: it requires screenshot blocking while this phone allows
         * screenshots, or the setting is not read yet — no sender text, no message text); otherwise [Detailed].
         * [locked] is REQUIRED, so a caller cannot leave a chat's lock out of a notification by omission.
         */
        fun noticeFor(
            appLock: Boolean,
            previews: Boolean,
            senderTitle: String,
            body: String?,
            locked: Boolean,
        ): IncomingNotice {
            val hidden = appLock || locked || !previews
            return if (hidden || body.isNullOrBlank()) Generic else Detailed(senderTitle, body)
        }
    }
}
