package com.noop.ble

import com.noop.protocol.DeviceFamily

/**
 * A bonded WHOOP 4.0 whose vendor channel (command / event / data notify) has gone silent while the
 * standard 0x2A37 HR profile keeps streaming. Every inbound frame refreshes the keep-alive's
 * `lastDataAtMs`, so the ordinary stall bounce never fires, and every history request and battery poll
 * goes unanswered for as long as the link stays up. Twin of Swift `BLEManager.whoop4VendorChannelStalled`.
 */
internal object VendorChannelWatchdog {
    /** The app polls GET_BATTERY_LEVEL on the vendor channel every ~60 s and a healthy strap also emits
     *  console and event frames (a field log: one every ~12 s, never more than 60 s apart), so 300 s is
     *  five unanswered polls. */
    const val SILENCE_FUSE_MS = 300_000L

    /** A strap still wedged after a re-bond (#2991 needed a strap reboot) is retried every 15 min rather
     *  than every keep-alive tick. */
    const val BOUNCE_SPACING_MS = 900_000L

    /** Bounce only a bonded 4.0 outside an offload (the offload has its own idle watchdog), after the
     *  silence fuse, and no sooner than the spacing after the previous such bounce. */
    fun stalled(
        family: DeviceFamily, bonded: Boolean, backfilling: Boolean,
        vendorSilentMs: Long, msSinceLastStallBounce: Long?,
    ): Boolean {
        if (family != DeviceFamily.WHOOP4 || !bonded || backfilling || vendorSilentMs <= SILENCE_FUSE_MS) return false
        return msSinceLastStallBounce == null || msSinceLastStallBounce >= BOUNCE_SPACING_MS
    }
}
