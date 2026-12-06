package app.msgr.core.safety

/**
 * What a safety-number code scanned by the chat-list camera matched (MSGR-31.13-ANDROID). The camera has no
 * conversation of its own, so the code is compared with the safety number of every chat this device can compute one
 * for; the result is shown, never written — a scan never marks anyone verified (MSGR-2.6's rule).
 */
sealed interface SafetyNumberMatch {
    /** The code is the safety number this device shares with [aci]. */
    data class Match(
        val aci: String,
    ) : SafetyNumberMatch

    /** A readable safety-number code that matches none of this device's chats. */
    data object NoMatch : SafetyNumberMatch

    /** Not a safety-number code this version reads. */
    data object Unreadable : SafetyNumberMatch

    companion object {
        /**
         * Compares [scannedText] with each of [candidates] (peer aci -> the safety number shared with them) through
         * [SafetyNumbers.compare], in order; the first [ScanResult.Match] wins. Pure and never throwing.
         */
        // detekt ReturnCount: not a code at all, the first match, or what the comparisons said.
        @Suppress("ReturnCount")
        fun find(
            scannedText: String,
            candidates: List<Pair<String, SafetyNumber>>,
        ): SafetyNumberMatch {
            if (!SafetyNumbers.isScannablePayload(scannedText)) return Unreadable
            var readable = candidates.isEmpty()
            for ((aci, number) in candidates) {
                when (SafetyNumbers.compare(number, scannedText)) {
                    ScanResult.Match -> return Match(aci)
                    ScanResult.Mismatch -> readable = true
                    ScanResult.Unreadable -> Unit
                }
            }
            return if (readable) NoMatch else Unreadable
        }

        /**
         * [find] over [acis] with each chat's number computed by [numberOf] (null: no key on record) only when every
         * chat before it did not match, so a match stops the work — the camera's comparison of a scanned code, where
         * one number costs 5200 hash iterations. Same answers as [find] over the computed candidates.
         */
        // detekt ReturnCount: not a code at all, the first match, or what the comparisons said.
        @Suppress("ReturnCount")
        suspend fun firstOf(
            scannedText: String,
            acis: Collection<String>,
            numberOf: suspend (String) -> SafetyNumber?,
        ): SafetyNumberMatch {
            if (!SafetyNumbers.isScannablePayload(scannedText)) return Unreadable
            var compared = false
            var readable = false
            for (aci in acis) {
                val number = numberOf(aci) ?: continue
                compared = true
                when (SafetyNumbers.compare(number, scannedText)) {
                    ScanResult.Match -> return Match(aci)
                    ScanResult.Mismatch -> readable = true
                    ScanResult.Unreadable -> Unit
                }
            }
            return if (readable || !compared) NoMatch else Unreadable
        }
    }
}
