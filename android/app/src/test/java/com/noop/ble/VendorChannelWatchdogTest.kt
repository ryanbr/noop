package com.noop.ble

import com.noop.protocol.DeviceFamily
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Twin of the macOS `BLEManagerVendorChannelWatchdogTests`. */
class VendorChannelWatchdogTest {

    private fun stalled(
        family: DeviceFamily = DeviceFamily.WHOOP4, bonded: Boolean = true, backfilling: Boolean = false,
        silentMs: Long, sinceBounceMs: Long? = null,
    ) = VendorChannelWatchdog.stalled(family, bonded, backfilling, silentMs, sinceBounceMs)

    /** THE REGRESSION TEST: over an hour of vendor silence on a bonded 4.0 while HR still flows. */
    @Test fun longVendorSilenceOnBondedWhoop4Bounces() = assertTrue(stalled(silentMs = 3_960_000))

    @Test fun silenceWithinTheFuseDoesNotBounce() {
        assertFalse(stalled(silentMs = 60_000))
        assertFalse(stalled(silentMs = VendorChannelWatchdog.SILENCE_FUSE_MS))
        assertTrue(stalled(silentMs = VendorChannelWatchdog.SILENCE_FUSE_MS + 1))
    }

    @Test fun onlyABondedWhoop4OutsideAnOffloadIsBounced() {
        assertFalse(stalled(family = DeviceFamily.WHOOP5, silentMs = 3_600_000))
        assertFalse(stalled(bonded = false, silentMs = 3_600_000))
        assertFalse(stalled(backfilling = true, silentMs = 3_600_000))
    }

    @Test fun repeatBouncesAreSpaced() {
        assertFalse(stalled(silentMs = 3_600_000, sinceBounceMs = 301_000))
        assertFalse(stalled(silentMs = 3_600_000, sinceBounceMs = VendorChannelWatchdog.BOUNCE_SPACING_MS - 1))
        assertTrue(stalled(silentMs = 3_600_000, sinceBounceMs = VendorChannelWatchdog.BOUNCE_SPACING_MS))
    }
}
