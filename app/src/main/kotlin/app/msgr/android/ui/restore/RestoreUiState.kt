package app.msgr.android.ui.restore

import app.msgr.core.backup.RecoveryKey

/** What the restore step renders (MSGR-9.2-ANDROID): the offer, or the key entry with what has been typed so far. */
data class RestoreUiState(
    val entering: Boolean = false,
    val input: String = "",
    val busy: Boolean = false,
    val notice: String? = null,
) {
    /** True once [input] is a whole key: 64 characters of the alphabet. */
    val complete: Boolean get() = input.length == RecoveryKey.KEY_CHARS

    /** Never the typed key. */
    override fun toString(): String = "RestoreUiState(entering=$entering, chars=${input.length}, busy=$busy)"
}
