package app.msgr.core.live

/**
 * What a new-message notification may show (MSGR-3.7-ANDROID). Pure so the app-lock rule is JVM-tested; :app maps
 * [Generic] to its localized "msgr" / "New message" resources.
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

    /** The app-lock version: no sender, no body — just "New message". */
    data object Generic : IncomingNotice

    /** The notice rule. */
    companion object {
        /**
         * The notice for a message from [senderTitle] reading [body]: [Generic] whenever [appLock] is on (MSGR-3.8:
         * a locked app shows nothing of the conversation), otherwise [Detailed].
         */
        fun noticeFor(
            appLock: Boolean,
            senderTitle: String,
            body: String,
        ): IncomingNotice = if (appLock) Generic else Detailed(senderTitle, body)
    }
}
