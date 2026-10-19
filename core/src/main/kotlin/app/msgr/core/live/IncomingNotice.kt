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
         * attachment or other body-less message never posts an empty detailed notification); otherwise [Detailed].
         */
        fun noticeFor(
            appLock: Boolean,
            previews: Boolean,
            senderTitle: String,
            body: String?,
        ): IncomingNotice = if (appLock || !previews || body.isNullOrBlank()) Generic else Detailed(senderTitle, body)
    }
}
