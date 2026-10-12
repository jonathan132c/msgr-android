package app.msgr.core.messaging

/**
 * The two privacy settings the messaging rules read (MSGR-3.6-ANDROID; the screen that changes them is
 * MSGR-3.8-ANDROID). Both default ON; :app's MsgrSettingsStore implements this over its encrypted preferences.
 * Read on every use, never cached, so a change applies to the very next receipt or keystroke.
 */
interface MessagingPrefs {
    /** read_receipts: send a read receipt when a message is shown. */
    fun readReceipts(): Boolean = true

    /** typing_indicators: send started/stopped while composing. */
    fun typingIndicators(): Boolean = true
}
