package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Net Energy Key Metrics tile: the raw token matches Swift `KeyMetric.netEnergy`, it is opt-in, and the value reads signed. */
class KeyMetricNetEnergyTest {
    @Test fun rawTokenRoundTrips() {
        assertEquals(KeyMetric.NET_ENERGY, KeyMetric.fromRaw("netEnergy"))
        assertEquals("netEnergy", KeyMetric.NET_ENERGY.raw)
    }

    @Test fun notInDefaultOrder() {
        assertFalse(KeyMetric.defaultOrder.contains(KeyMetric.NET_ENERGY))
        assertFalse(KeyMetricPrefs.decodeEnabled("").contains(KeyMetric.NET_ENERGY))
    }

    @Test fun valueIsSignedWholeKcal() {
        assertEquals("+120", netEnergyTileValue(119.6))
        assertEquals("-300", netEnergyTileValue(-300.4))
        assertEquals("-1", netEnergyTileValue(-0.5))
        assertEquals("0", netEnergyTileValue(0.0))
        assertNull(netEnergyTileValue(null))
    }
}
