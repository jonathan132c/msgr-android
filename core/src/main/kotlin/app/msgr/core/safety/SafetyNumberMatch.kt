package app.msgr.core.safety

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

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
         * [find] over [acis] with each chat's number computed by [numberOf] (null: no key on record) — the camera's
         * comparison of a scanned code, where one number costs a store read and 5200 hash iterations.
         * MSGR-11.222-ANDROID: up to [parallelism] numbers are computed at once (each [numberOf] call in its own child
         * coroutine, so a [numberOf] that hops to IO runs side by side), compared in [acis] order, and the first match
         * cancels the rest.
         * Same answers as [find] over the computed candidates: an earlier chat always wins over a later one, whichever
         * number finished first. A [numberOf] that throws fails the scan.
         */
        // detekt ReturnCount: not a code at all, the first match, or what the comparisons said.
        @Suppress("ReturnCount")
        suspend fun firstOf(
            scannedText: String,
            acis: Collection<String>,
            parallelism: Int = DEFAULT_PARALLELISM,
            numberOf: suspend (String) -> SafetyNumber?,
        ): SafetyNumberMatch {
            if (!SafetyNumbers.isScannablePayload(scannedText)) return Unreadable
            val gate = Semaphore(parallelism)
            return coroutineScope {
                val numbers = acis.map { aci -> aci to async { gate.withPermit { numberOf(aci) } } }
                var compared = false
                var readable = false
                for ((aci, pending) in numbers) {
                    val number = pending.await() ?: continue
                    compared = true
                    when (SafetyNumbers.compare(number, scannedText)) {
                        ScanResult.Match -> {
                            numbers.forEach { (_, other) -> other.cancel() }
                            return@coroutineScope Match(aci)
                        }
                        ScanResult.Mismatch -> readable = true
                        ScanResult.Unreadable -> Unit
                    }
                }
                if (readable || !compared) NoMatch else Unreadable
            }
        }

        /** How many chats' safety numbers [firstOf] computes at once: a few cores' worth, never one per chat. */
        const val DEFAULT_PARALLELISM = 4
    }
}
