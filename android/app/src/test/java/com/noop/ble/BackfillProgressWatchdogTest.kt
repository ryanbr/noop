package com.noop.ble

import com.noop.protocol.DeviceFamily
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Twin of the macOS `BLEManagerBackfillProgressTests`. */
class BackfillProgressWatchdogTest {

    private fun w4(type: Int) = ByteArray(8).also { it[4] = type.toByte() }
    private fun w5(type: Int) = ByteArray(12).also { it[8] = type.toByte() }

    /** THE REGRESSION TEST: PENDING, then only EVENT / CONSOLE frames — they must not keep the session open. */
    @Test fun eventAndConsoleBeforeHistoryAreNotProgress() {
        assertFalse(BackfillProgressWatchdog.isProgress(w4(48), DeviceFamily.WHOOP4, historyStarted = false))
        assertFalse(BackfillProgressWatchdog.isProgress(w4(50), DeviceFamily.WHOOP4, historyStarted = false))
    }

    @Test fun eventAndConsoleAfterHistoryStartedAreProgress() {
        assertTrue(BackfillProgressWatchdog.isProgress(w4(48), DeviceFamily.WHOOP4, historyStarted = true))
        assertTrue(BackfillProgressWatchdog.isProgress(w4(50), DeviceFamily.WHOOP4, historyStarted = true))
    }

    @Test fun historyAndMetadataAlwaysProgress() {
        for (t in listOf(47, 49, 56)) {
            assertTrue(BackfillProgressWatchdog.isProgress(w4(t), DeviceFamily.WHOOP4, historyStarted = false))
            assertTrue(BackfillProgressWatchdog.isProgress(w5(t), DeviceFamily.WHOOP5, historyStarted = false))
        }
        assertTrue(BackfillProgressWatchdog.startsHistory(w5(52), DeviceFamily.WHOOP5))
        assertFalse(BackfillProgressWatchdog.startsHistory(w4(52), DeviceFamily.WHOOP4))
    }

    @Test fun liveFloodAndShortFramesNeverProgress() {
        assertFalse(BackfillProgressWatchdog.isProgress(w4(43), DeviceFamily.WHOOP4, historyStarted = true))
        assertFalse(BackfillProgressWatchdog.isProgress(ByteArray(3), DeviceFamily.WHOOP4, historyStarted = true))
        // 5/MG reads byte 8, not byte 4.
        assertFalse(BackfillProgressWatchdog.isProgress(w4(47), DeviceFamily.WHOOP5, historyStarted = false))
    }

    @Test fun backstopEndsOnlyAStalledOpenSession() {
        assertFalse(BackfillProgressWatchdog.stalled(backfilling = true, msSinceProgress = 60_000))
        assertFalse(BackfillProgressWatchdog.stalled(backfilling = true, msSinceProgress = BackfillProgressWatchdog.STALL_BACKSTOP_MS))
        assertTrue(BackfillProgressWatchdog.stalled(backfilling = true, msSinceProgress = BackfillProgressWatchdog.STALL_BACKSTOP_MS + 1))
        assertFalse(BackfillProgressWatchdog.stalled(backfilling = false, msSinceProgress = 3_600_000))
    }
}
