package app.msgr.android.calls

import app.msgr.android.log.MsgrLogger
import org.webrtc.RTCStats
import org.webrtc.RTCStatsReport

/**
 * Debug-build call stats (MSGR-8.2-ANDROID, the "relayed video call" manual test in docs/manual-tests.md): from each
 * getStats() report, the selected candidate pair's LOCAL candidateType — "relay" proves the call goes through TURN —
 * and whether video frames flow in each direction. Logged as fixed event names only: never a candidate's address or
 * port, an SDP or an audio level. The release build's CallStatsLog does nothing.
 */
internal object CallStatsLog : CallStatsSink {
    private const val TAG = "msgr.call.stats"

    override fun onStats(report: RTCStatsReport) {
        val stats = report.statsMap
        val transport = stats.values.firstOrNull { it.type == "transport" }
        val pairId = transport?.members?.get("selectedCandidatePairId") as? String
        val localId = pairId?.let { stats[it] }?.members?.get("localCandidateId") as? String
        val type = localId?.let { stats[it] }?.members?.get("candidateType")
        MsgrLogger.info(TAG, candidateEvent(type))
        if (flowing(stats.values, "inbound-rtp", "framesDecoded")) MsgrLogger.info(TAG, "video_inbound_flowing")
        if (flowing(stats.values, "outbound-rtp", "framesEncoded")) MsgrLogger.info(TAG, "video_outbound_flowing")
    }

    /** The candidate type as one of four fixed event names: the type vocabulary is closed, so nothing else leaks. */
    private fun candidateEvent(type: Any?): String = when (type) {
        "relay" -> "selected_pair_local_candidateType_relay"
        "srflx" -> "selected_pair_local_candidateType_srflx"
        "prflx" -> "selected_pair_local_candidateType_prflx"
        "host" -> "selected_pair_local_candidateType_host"
        else -> "selected_pair_none"
    }

    private fun flowing(
        stats: Collection<RTCStats>,
        type: String,
        counter: String,
    ): Boolean = stats.any {
        it.type == type && it.members["kind"] == "video" && ((it.members[counter] as? Number)?.toLong() ?: 0L) > 0L
    }
}
