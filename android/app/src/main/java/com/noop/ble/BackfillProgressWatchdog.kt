package com.noop.ble

import com.noop.protocol.DeviceFamily

/**
 * Pure rules for the backfill idle watchdog: which offload frames count as progress, and when the
 * keep-alive backstop must end a session that stopped making progress. Twin of Swift
 * `BLEManager.offloadFrameIsProgress` / `BLEManager.backfillSessionStalled`.
 *
 * Why: a WHOOP 4.0 that acknowledges SEND_HISTORICAL_DATA with PENDING but never serves a record (seen on
 * hardware right after an iOS state restore, with GET_CLOCK also unanswered) still emits its own EVENT /
 * CONSOLE traffic. Counting that as progress re-armed the 60 s idle timeout forever, so the session never
 * ended and the app showed "Syncing" indefinitely. A real offload always opens with a METADATA
 * HISTORY_START, so gating EVENT / CONSOLE on "history started" leaves real offloads unaffected.
 */
object BackfillProgressWatchdog {
    /** Idle timeout (60 s) plus one keep-alive period (30 s). */
    const val STALL_BACKSTOP_MS = 90_000L

    private fun typeByte(frame: ByteArray, family: DeviceFamily): Int? {
        val typeIndex = if (family == DeviceFamily.WHOOP5) 8 else 4
        return if (frame.size <= typeIndex) null else frame[typeIndex].toInt() and 0xFF
    }

    /** True for a frame that proves the strap is serving history: HISTORICAL_DATA (47), METADATA
     *  (49 / puffin 56), or the 5/MG history IMU body (52). */
    fun startsHistory(frame: ByteArray, family: DeviceFamily): Boolean =
        when (typeByte(frame, family)) {
            47, 49, 56 -> true
            52 -> family == DeviceFamily.WHOOP5
            else -> false
        }

    /** Whether an offload frame re-arms the idle watchdog. EVENT (48) / CONSOLE_LOGS (50) only count
     *  once history has started this session. */
    fun isProgress(frame: ByteArray, family: DeviceFamily, historyStarted: Boolean): Boolean {
        if (startsHistory(frame, family)) return true
        return when (typeByte(frame, family)) {
            48, 50 -> historyStarted
            else -> false
        }
    }

    /** True when the keep-alive backstop should end the open session. */
    fun stalled(backfilling: Boolean, msSinceProgress: Long): Boolean =
        backfilling && msSinceProgress > STALL_BACKSTOP_MS
}
