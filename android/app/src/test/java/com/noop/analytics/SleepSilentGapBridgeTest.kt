package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin twin of `SleepSilentGapBridgeTests`.
 *
 * [SleepStager.hrSleepBandAcross] reads `(a, b]`, and `b` is the first sample after the gap. When a strap
 * banks HR and motion together, a total dropout therefore still leaves one beat in the interval, and that
 * single beat vouched for the whole gap. On a real WHOOP 5.0 night the hours after a four-hour dropout
 * were joined to the minutes before it, the run was more than half HR gap, and the off-wrist backstop
 * dropped the night, worn hours included.
 */
class SleepSilentGapBridgeTest {

    private val dev = "dev"
    private val baseline = 60.0
    private val boundS = SleepStager.sparseBridgeGapMin * 60L

    private fun hr(ts: List<Long>, bpm: Int = 50) = ts.map { HrSample(deviceId = dev, ts = it, bpm = bpm) }

    // ── hrSleepBandAcross ────────────────────────────────────────────────────

    /** The defect itself: the only beat in the interval is the one that ends the gap. */
    @Test
    fun `the beat that ends a gap does not vouch for it`() {
        assertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600L, hr(listOf(0L, 4 * 3600L)), baseline))
    }

    /** HR that covers only the start of the interval says nothing about the silent rest of it. */
    @Test
    fun `a silent tail is not vouched for by the head`() {
        assertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600L, hr((60L..3600L step 60).toList()), baseline))
    }

    /** The bound is inclusive, matching the bridge's own `gap > bridgeGapS`. */
    @Test
    fun `the bound is the bridge's own`() {
        assertTrue(SleepStager.hrSleepBandAcross(0, boundS, hr(listOf(boundS)), baseline))
        assertFalse(SleepStager.hrSleepBandAcross(0, boundS + 1, hr(listOf(boundS + 1)), baseline))
    }

    /** A motion-only dropout is what the bridge exists for: HR keeps reporting, so it still vouches. */
    @Test
    fun `HR reporting through the gap still vouches`() {
        val ts = (600L..4 * 3600L step 600).toList()
        assertTrue(SleepStager.hrSleepBandAcross(0, 4 * 3600L, hr(ts), baseline))
        assertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600L, hr(ts, bpm = 90), baseline))
    }

    /**
     * Verbatim stdout of the Swift `hrSleepBandAcross` (with `largestGapS` and `median`), compiled
     * standalone and run over these 80 generated intervals. Regenerate it from Swift, never by hand.
     */
    @Test
    fun `matches the Swift twin over generated intervals`() {
        val swift = "10001010110100001001101101001000000000100100111110001000010101010100010011110111"
        var seed = 20261226uL
        fun next(n: Int): Int {
            seed = seed * 6364136223846793005uL + 1442695040888963407uL
            return ((seed shr 33) % n.toULong()).toInt()
        }
        val out = StringBuilder()
        repeat(80) {
            val b = 600 + next(20_000)
            var t = 0
            val hr = ArrayList<HrSample>()
            val step = 1 + next(14_000)
            while (true) {
                t += 1 + next(step)
                if (t > b) break
                hr.add(HrSample(deviceId = dev, ts = t.toLong(), bpm = 54 + next(14)))
            }
            if (next(2) == 0) hr.add(HrSample(deviceId = dev, ts = b.toLong(), bpm = 50))
            out.append(if (SleepStager.hrSleepBandAcross(0, b.toLong(), hr, 58.0)) "1" else "0")
        }
        assertEquals(swift, out.toString())
    }

    // ── end to end through detectSleep ───────────────────────────────────────

    private val refMidnight = 1_749_513_600L            // 2025-06-10 00:00:00 UTC
    private fun at(min: Int): Long = refMidnight + min * 60L

    private fun still(from: Int, to: Int) =
        (at(from) until at(to) step 60).map { GravitySample(deviceId = dev, ts = it, x = 0.0, y = 0.0, z = 1.0) }

    private fun moving(from: Int, to: Int) =
        (at(from) until at(to) step 60).mapIndexed { i, t ->
            if (i % 2 == 0) GravitySample(deviceId = dev, ts = t, x = 1.0, y = 0.0, z = 0.0)
            else GravitySample(deviceId = dev, ts = t, x = 0.0, y = 1.0, z = 0.0)
        }

    private fun beats(from: Int, to: Int, bpm: Int) =
        (at(from) until at(to)).map { HrSample(deviceId = dev, ts = it, bpm = bpm) }

    private class Night(val hr: List<HrSample>, val grav: List<GravitySample>, val resume: Int)

    /**
     * An active evening, [before] minutes of stillness from 01:00, [gap] minutes with no data of any
     * kind, then [after] minutes of worn sleep and an active half hour.
     */
    private fun night(before: Int, gap: Int, after: Int): Night {
        val resume = 60 + before + gap
        val wake = resume + after
        return Night(
            hr = beats(-240, 60, 90) + beats(60, 60 + before, 52) + beats(resume, wake, 52) + beats(wake, wake + 30, 90),
            grav = moving(-240, 60) + still(60, 60 + before) + still(resume, wake) + moving(wake, wake + 30),
            resume = resume,
        )
    }

    /** The field shape: a short still stretch, four hours of nothing, then a worn night. */
    @Test
    fun `the worn hours after a dropout are kept`() {
        val n = night(before = 40, gap = 235, after = 150)
        val lines = ArrayList<String>()
        val out = SleepStager.detectSleep(hr = n.hr, gravity = n.grav, traceSink = { lines.add(it) })
        assertEquals("the worn hours must be kept.\n" + lines.joinToString("\n"), 1, out.size)
        // The still-window straddles the run edge, so allow it to land a few minutes inside the block.
        assertEquals(at(n.resume).toDouble(), out[0].start.toDouble(), 600.0)
        assertFalse(
            "the off-wrist backstop must not see a run that spans the gap",
            lines.any { it.contains("gate=offWrist") },
        )
    }

    /**
     * The other outcome of the same join: with enough worn time on both sides the run survived, and the
     * silent hours inside it were scored as sleep. Each side must stand on its own.
     */
    @Test
    fun `no session spans a silent gap past the bound`() {
        val n = night(before = 180, gap = 120, after = 180)
        val out = SleepStager.detectSleep(hr = n.hr, gravity = n.grav)
        assertEquals(2, out.size)
        for (s in out) assertFalse("a session spans the silent gap", s.start < at(240) && s.end > at(n.resume))
    }

    /** A dropout within the bound is still joined, so a night with a short dropout is not split. */
    @Test
    fun `a dropout within the bound is still joined`() {
        val n = night(before = 180, gap = 60, after = 180)
        assertEquals(1, SleepStager.detectSleep(hr = n.hr, gravity = n.grav).size)
    }
}
