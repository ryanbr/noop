package com.noop.ui

import com.noop.analytics.EnergyDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnergyScreenTest {
    private val days = listOf(
        EnergyDay("2026-12-01", 2500.0, 2000.0),
        EnergyDay("2026-12-02", 2400.0, null),
        EnergyDay("2026-12-03", null, null),
    )

    @Test fun readoutIsSelectedDayElseLatestWithData() {
        assertEquals("2026-12-01", energyReadoutDay(days, "2026-12-01")!!.day)
        assertEquals("2026-12-02", energyReadoutDay(days, null)!!.day)
        assertNull(energyReadoutDay(days.takeLast(1), null))
    }

    @Test fun signedKcalAndKgText() {
        assertEquals("+120", energySignedKcal(120.4))
        assertEquals("-300", energySignedKcal(-300.0))
        assertEquals("0", energySignedKcal(0.2))
        assertEquals("+0.50 kg", energyKgText(0.5))
        assertEquals("−0.65 kg", energyKgText(-5000.0 / 7700.0))
        assertEquals("0.00 kg", energyKgText(0.0))
    }
}
