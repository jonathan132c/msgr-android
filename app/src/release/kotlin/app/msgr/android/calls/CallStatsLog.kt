package app.msgr.android.calls

import org.webrtc.RTCStatsReport

/** Release-build call stats (MSGR-8.2-ANDROID): nothing is logged; the debug build's CallStatsLog logs the evidence. */
internal object CallStatsLog : CallStatsSink {
    override fun onStats(report: RTCStatsReport) = Unit
}
