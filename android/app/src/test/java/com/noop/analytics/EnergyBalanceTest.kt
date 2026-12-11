package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Same cases and expected values as the Swift twin's `EnergyBalanceTests`. */
class EnergyBalanceTest {
    @Test fun netIsIntakeMinusBurned() {
        val d = EnergyBalance.days(listOf("2026-12-01" to 2500.0), listOf("2026-12-01" to 2000.0),
                                   emptyList(), "2026-12-01", "2026-12-01")
        assertEquals(listOf(EnergyDay("2026-12-01", 2500.0, 2000.0)), d)
        assertEquals(-500.0, d[0].net!!, 0.0)
    }

    @Test fun missingIntakeHasNoNet() {
        val d = EnergyBalance.days(listOf("2026-12-01" to 2500.0), emptyList(), emptyList(),
                                   "2026-12-01", "2026-12-01")
        assertNull(d[0].net)
        assertEquals(2500.0, d[0].burned!!, 0.0)
    }

    @Test fun primaryIntakeWinsOverFallback() {
        val d = EnergyBalance.days(emptyList(), listOf("2026-12-01" to 1800.0),
                                   listOf("2026-12-01" to 2200.0, "2026-12-02" to 1500.0),
                                   "2026-12-01", "2026-12-02")
        assertEquals(listOf(1800.0, 1500.0), d.map { it.intake })
    }

    @Test fun fillsEveryDayInRange() {
        val d = EnergyBalance.days(listOf("2026-12-02" to 2400.0), emptyList(), emptyList(),
                                   "2026-12-01", "2026-12-03")
        assertEquals(listOf("2026-12-01", "2026-12-02", "2026-12-03"), d.map { it.day })
        assertNull(d[0].burned)
        assertNull(d[2].burned)
    }

    @Test fun fillsAcrossMonthEnd() {
        val d = EnergyBalance.days(emptyList(), emptyList(), emptyList(), "2026-11-29", "2026-12-02")
        assertEquals(listOf("2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02"), d.map { it.day })
    }

    @Test fun summarySkipsTodayAndIncomplete() {
        val days = listOf(
            EnergyDay("2026-12-01", 2500.0, 2000.0),   // -500
            EnergyDay("2026-12-02", 2000.0, 2300.0),   // +300
            EnergyDay("2026-12-03", 2000.0, null),     // incomplete
            EnergyDay("2026-12-04", 1500.0, 500.0),    // today, -1000
        )
        assertEquals(EnergySummary(-200.0, 2), EnergyBalance.summary(days, "2026-12-04"))
        assertEquals(0, EnergyBalance.summary(listOf(days[2]), "2026-12-04").countedDays)
    }

    @Test fun sevenThousandSevenHundredKcalIsOneKilo() {
        assertEquals(-1.0, EnergySummary(-7_700.0, 7).kg, 1e-9)
        assertEquals(0.5, EnergySummary(3_850.0, 7).kg, 1e-9)
    }
}
