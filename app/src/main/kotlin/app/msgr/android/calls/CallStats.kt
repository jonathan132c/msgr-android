package app.msgr.android.calls

import org.webrtc.RTCStatsReport

/**
 * Where each call's periodic getStats() report goes besides the speaking detector (MSGR-8.2-ANDROID): the debug build's
 * CallStatsLog logs which candidate type the selected pair uses and whether video flows each way — the evidence the
 * "relayed video call" manual test reads — and the release build's does nothing.
 */
internal fun interface CallStatsSink {
    /** Inspects one report; must never log a candidate's address, an SDP or an audio level. */
    fun onStats(report: RTCStatsReport)
}

/** The audio levels in one stats report (0.0..1.0, libwebrtc's audioLevel), null when the report has none yet. */
internal class AudioLevels(
    val local: Double?,
    val remote: Double?,
) {
    /** Reading them out of libwebrtc's standard stats: media-source (ours) and inbound-rtp (theirs), audio only. */
    companion object {
        fun of(report: RTCStatsReport): AudioLevels {
            var local: Double? = null
            var remote: Double? = null
            report.statsMap.values.forEach { stats ->
                val members = stats.members
                if (members["kind"] != "audio") return@forEach
                val level = (members["audioLevel"] as? Number)?.toDouble() ?: return@forEach
                when (stats.type) {
                    "media-source" -> local = level
                    "inbound-rtp" -> remote = level
                }
            }
            return AudioLevels(local, remote)
        }
    }
}
