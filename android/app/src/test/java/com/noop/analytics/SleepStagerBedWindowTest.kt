package com.noop.analytics

import com.noop.data.EventRow
import com.noop.data.HrSample
import com.noop.data.RrInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ring's own bed window (0x76) as the bounds of a night that arrived without a hypnogram.
 * Swift twin: `SleepStagerBedWindowTests`, same numbers.
 */
class SleepStagerBedWindowTest {
    private val day = "2026-01-10"
    private val bed = 1_768_000_020L          // on a whole minute
    private val wake = bed + 8 * 3600L
    private val window = SleepStager.BedWindow(bed, wake)

    /** Awake at 90 for 6 h, then in bed for 8 h: the first 90 min still at 90, then asleep between 52 and 60. */
    private fun night(): Pair<List<HrSample>, List<RrInterval>> {
        val hr = (bed - 6 * 3600L until wake step 5L).map { t ->
            val asleep = t >= bed + 90 * 60L
            HrSample("d", t, if (asleep) 56 + (Math.sin((t - bed) / 900.0) * 4).toInt() else 90)
        }
        return hr to hr.map { RrInterval("d", it.ts, 60_000 / it.bpm) }
    }

    private fun event(ts: Long, start: Long, end: Long, kind: String = "OURA_BED_WINDOW") =
        EventRow("d", ts, kind, "{\"end_ts\":$end,\"start_ts\":$start}")

    private fun stored(start: Long, end: Long) = DetectedSleep(
        start = start, end = end, efficiency = 0.9,
        stages = listOf(StageSegment(start, end, "light")), restingHR = null, avgHRV = null,
    )

    @Test
    fun `the latest statement of a night wins`() {
        val events = listOf(
            event(bed + 3600, bed, bed + 3500), event(wake + 60, bed, wake), event(bed + 7200, bed, bed + 7100),
            event(bed - 40_000, bed - 50_000, bed - 45_000), event(wake + 90, 1, 2, kind = "OURA_HRV"),
            EventRow("d", wake + 95, "OURA_BED_WINDOW", "not json"),
        )
        assertEquals(listOf(SleepStager.BedWindow(bed - 50_000, bed - 45_000), window), SleepStager.bedWindows(events))
    }

    @Test
    fun `choosing NOOP ignores the ring's window`() {
        val events = listOf(event(wake + 60, bed, wake))
        assertEquals(1, SleepStager.bedWindows(events, SleepTimeSource.RING).size)
        assertTrue(SleepStager.bedWindows(events, SleepTimeSource.NOOP).isEmpty())
        assertEquals("the ring is the default", SleepTimeSource.RING, SleepTimeSource.fromPersisted(null))
        assertEquals(SleepTimeSource.RING, SleepTimeSource.fromPersisted("unknown"))
        assertEquals(SleepTimeSource.NOOP, SleepTimeSource.fromPersisted("noop"))
    }

    @Test
    fun `the ring's bounds replace the heart-rate guess`() {
        val (hr, rr) = night()
        val guess = SleepStager.sessionsWithoutHypnogram(day, emptyList(), hr, rr, emptyList())
        assertFalse("without the window the bounds come from heart rate", guess.any { it.start == bed })
        val out = SleepStager.sessionsWithoutHypnogram(day, listOf(window), hr, rr, emptyList())
        assertEquals("the overlapping heart-rate run must not survive as a second night", 1, out.size)
        val s = out.single()
        assertEquals(bed to wake, s.start to s.end)
        assertTrue("the stages are still NOOP's estimate", s.hrOnly)
        assertEquals(bed, s.stages.first().start)
        assertEquals(wake, s.stages.last().end)
        assertTrue("no gap, no overlap", s.stages.zipWithNext().all { (a, b) -> a.end == b.start })
        assertEquals("90 bpm against a night in the fifties is not sleep", "wake", s.stages.first().stage)
        assertEquals(1 - 90.0 / 480.0, s.efficiency, 0.01)
    }

    @Test
    fun `a stored hypnogram always wins`() {
        val (hr, rr) = night()
        assertTrue(SleepStager.bedWindowSessions(day, listOf(window), known = listOf(stored(bed + 600, wake - 600)),
            hr = hr, rr = rr, resp = emptyList()).isEmpty())
    }

    /** The lookback covers two evenings: last night's hypnogram must not hide tonight's missing one. */
    @Test
    fun `an earlier night's hypnogram does not block this night`() {
        val (hr, rr) = night()
        assertEquals(1, SleepStager.bedWindowSessions(day, listOf(window),
            known = listOf(stored(bed - 90_000, bed - 60_000)), hr = hr, rr = rr, resp = emptyList()).size)
    }

    @Test
    fun `a window without enough heart rate or time is not staged`() {
        val (hr, rr) = night()
        val lines = ArrayList<String>()
        assertTrue(SleepStager.bedWindowSessions(day, listOf(window), hr = hr.filter { it.ts < bed + 2 * 3600L },
            rr = rr, resp = emptyList(), traceSink = { lines.add(it) }).isEmpty())
        assertEquals(listOf("[sleep] ring bed window day=2026-01-10 minutes=480 hrCoveragePct=25 kept=false"), lines)
        assertTrue(SleepStager.bedWindowSessions(day, listOf(SleepStager.BedWindow(bed, bed + 1800)),
            hr = hr, rr = rr, resp = emptyList()).isEmpty())
    }

    @Test
    fun `raised heart rate must last twenty minutes`() {
        fun samples(raised: Int) =
            (0 until 300).map { HrSample("d", bed + it * 60L, if (it in 100 until 100 + raised) 80 else 55) }
        assertTrue(SleepStager.raisedHrSpans(samples(19)).isEmpty())
        assertEquals(listOf(bed + 100 * 60L to bed + 120 * 60L), SleepStager.raisedHrSpans(samples(20)))
        assertTrue(SleepStager.raisedHrSpans(emptyList()).isEmpty())
    }

    @Test
    fun `overlayWake splits and merges without moving the bounds`() {
        val stages = listOf(StageSegment(0, 100, "light"), StageSegment(100, 200, "deep"), StageSegment(200, 300, "wake"))
        assertEquals(
            listOf(StageSegment(0, 50, "light"), StageSegment(50, 120, "wake"), StageSegment(120, 180, "deep"),
                StageSegment(180, 300, "wake")),
            SleepStager.overlayWake(stages, listOf(50L to 120L, 180L to 210L)),
        )
        assertEquals(stages, SleepStager.overlayWake(stages, emptyList()))
    }
}
