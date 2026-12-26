package com.noop.analytics

import com.noop.data.GravitySample
import com.noop.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToLong

/**
 * "Use the strap's sleep onset" (Refs #271): before the strap's own persistent onset, time it did not
 * score asleep becomes wake. Kotlin twin of SleepBandOnsetTests, plus the cross-platform oracle.
 */
class SleepBandOnsetTest {
    /** Deliberately off the wall-clock 30 s grid. */
    private val start = 1_000L
    private val end = 1_000L + 80 * 30

    /** One sample inside each listed epoch of the session grid. */
    private fun band(vararg runs: Pair<IntRange, Int>): List<Pair<Long, Int>> =
        runs.flatMap { (epochs, state) -> epochs.map { (start + it * 30L + 5) to state } }

    /** Offsets from [start]. */
    private fun seg(from: Int, to: Int, stage: String) = StageSegment(start + from, start + to, stage)

    private fun refine(segments: List<StageSegment>, state: List<Pair<Long, Int>>) =
        SleepBandOnset.refine(segments, start, end, state)

    private val allLight get() = listOf(seg(0, 2400, "light"))

    @Test
    fun leadingStillAndWakeEpochsBecomeWake() {
        val state = band(0..9 to 1, 10..12 to 0, 13..14 to 3, 15..39 to 2, 40..79 to 1)
        assertEquals(listOf(seg(0, 450, "wake"), seg(450, 2400, "light")), refine(allLight, state))
    }

    @Test
    fun anEpochTheStrapScoredAsleepBeforeTheOnsetIsKept() {
        val state = band(0..4 to 0, 5..7 to 2, 8..9 to 1, 10..29 to 2)
        assertEquals(
            listOf(seg(0, 150, "wake"), seg(150, 240, "light"), seg(240, 300, "wake"), seg(300, 2400, "light")),
            refine(allLight, state),
        )
    }

    @Test
    fun unknownEpochsAreKept() {
        val state = band(0..3 to 1, 7..9 to 1, 10..29 to 2)
        assertEquals(
            listOf(seg(0, 120, "wake"), seg(120, 210, "light"), seg(210, 300, "wake"), seg(300, 2400, "light")),
            refine(allLight, state),
        )
    }

    @Test
    fun nineteenAsleepEpochsAreNotAnOnsetAndTwentyAre() {
        assertEquals(allLight, refine(allLight, band(0..4 to 0, 5..23 to 2, 24..40 to 1)))
        assertEquals(
            listOf(seg(0, 150, "wake"), seg(150, 2400, "light")),
            refine(allLight, band(0..4 to 0, 5..24 to 2, 25..40 to 1)),
        )
    }

    @Test
    fun anEpochWithoutASampleBreaksTheRun() {
        assertEquals(allLight, refine(allLight, band(0..4 to 0, 5..14 to 2, 16..25 to 2)))
    }

    @Test
    fun theLastSampleInsideAnEpochWins() {
        val state = listOf((start + 20) to 0, (start + 2) to 2) + band(1..20 to 2)
        assertEquals(listOf(seg(0, 30, "wake"), seg(30, 2400, "light")), refine(allLight, state))
    }

    @Test
    fun emptyBandAndNoOnsetAreIdentical() {
        val segments = listOf(seg(0, 95, "wake"), seg(95, 2400, "deep"))
        assertEquals(segments, refine(segments, emptyList()))
        assertEquals(segments, refine(segments, band(0..79 to 1)))
    }

    @Test
    fun boundsAndEverythingAfterTheOnsetAreUnchanged() {
        val segments = listOf(
            seg(0, 600, "light"), seg(600, 900, "deep"), seg(900, 1200, "wake"), seg(1200, 2400, "rem"),
        )
        val out = refine(segments, band(0..9 to 0, 10..29 to 2, 30..79 to 0))
        assertEquals(listOf(seg(0, 300, "wake"), seg(300, 600, "light")) + segments.drop(1), out)
        assertEquals(start, out.first().start)
        assertEquals(end, out.last().end)
    }

    @Test
    fun aSegmentBoundaryOffTheGridIsSplitAtExactEpochEdges() {
        val segments = listOf(seg(0, 95, "light"), seg(95, 185, "rem"), seg(185, 2400, "deep"))
        val out = refine(segments, band(0..1 to 0, 2..2 to 2, 3..5 to 1, 6..25 to 2))
        assertEquals(
            listOf(
                seg(0, 60, "wake"), seg(60, 90, "light"), seg(90, 180, "wake"),
                seg(180, 185, "rem"), seg(185, 2400, "deep"),
            ),
            out,
        )
    }

    @Test
    fun disabledIsIdentity() {
        val state = band(0..9 to 0, 10..29 to 2)
        assertEquals(allLight, SleepBandOnset.apply(allLight, start, end, state, enabled = false))
        assertNotEquals(allLight, SleepBandOnset.apply(allLight, start, end, state, enabled = true))
    }

    @Test
    fun theSessionOverloadRecomputesEfficiencyOnly() {
        val session = DetectedSleep(start, end, 1.0, allLight, restingHR = 50, avgHRV = 60.0)
        val state = band(0..14 to 1, 15..39 to 2)
        val out = SleepBandOnset.refine(session, state)
        assertEquals(1950.0 / 2400.0, out.efficiency, 1e-12)
        assertEquals(start, out.start)
        assertEquals(end, out.end)
        assertEquals(50, out.restingHR)
        assertEquals(60.0, out.avgHRV!!, 0.0)
    }

    @Test
    fun analyzeDayAppliesItOnlyWithTheToggleOn() {
        val day = "2026-07-27"
        val dayStart = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        // An active hour, then seven still hours at a low heart rate, then an active hour.
        val from = dayStart - 3 * 3600
        val still = from + 3600
        val up = still + 7 * 3600
        val to = up + 3600
        val hr = (from until to).map { HrSample("t", it, if (it >= still && it < up) 50 else 90) }
        val gravity = (from until to).map { ts ->
            val jolt = (ts < still || ts >= up) && ts % 2 == 0L
            GravitySample("t", ts, if (jolt) 0.7 else 0.0, 0.0, if (jolt) 0.7 else 1.0)
        }
        val profile = UserProfile(weightKg = 75.0, heightCm = 178.0, age = 30.0, sex = "male")
        fun scoreNight(state: List<Pair<Long, Int>>, enabled: Boolean) = AnalyticsEngine.analyzeDay(
            day = day, hr = hr, rr = emptyList(), gravity = gravity, profile = profile,
            bandSleepState = state, useBandSleepOnset = enabled,
        )

        val detected = scoreNight(emptyList(), false).sleepSessions.first()
        // The strap reads "still" for the first 30 minutes of the detected night, then "asleep".
        val onset = detected.start + 1800
        val state = (detected.start until detected.end step 10).map { it to (if (it < onset) 1 else 2) }

        val off = scoreNight(state, false)
        val on = scoreNight(state, true)
        val before = off.sleepSessions.first()
        val after = on.sleepSessions.first()
        assertEquals(SleepBandOnset.refine(before, state), after)
        assertEquals(before.start, after.start)
        assertEquals(before.end, after.end)
        assertTrue(after.stages.filter { it.start < onset }.all { it.stage == "wake" })
        assertNotNull(on.daily.totalSleepMin)
        assertTrue(on.daily.totalSleepMin!! < off.daily.totalSleepMin!!)
        assertTrue(after.efficiency < before.efficiency)
    }

    // ── Cross-platform oracle ────────────────────────────────────────────────
    // [swiftOracle] is the stdout of the shipped Swift `SleepBandOnset.swift`, compiled standalone and run
    // over the 60 cases the same generator below builds. Each line: case, efficiency in millionths (-1
    // where the session came back untouched), then the segments as offsets from the session start.

    private var rngState: ULong = 271uL

    private fun rnd(n: Int): Int {
        rngState = rngState * 6364136223846793005uL + 1442695040888963407uL
        return ((rngState shr 33) % n.toULong()).toInt()
    }

    @Test
    fun matchesTheSwiftImplementation() {
        val stages = listOf("wake", "light", "deep", "rem")
        val actual = (0 until 60).map { c ->
            val s = 30_000L + rnd(30)
            val e = s + 900 + rnd(3000)
            val segments = ArrayList<StageSegment>()
            var t = s
            // Even cases cut on wall-clock 30 s edges (as V2 does), odd cases on the session grid (V1).
            while (t < e) {
                var next = t + 30 * (1 + rnd(20))
                if (c % 2 == 0) next -= next % 30
                if (next <= t) next = t + 30
                next = minOf(next, e)
                val stage = stages[rnd(4)]
                val last = segments.lastOrNull()
                if (last != null && last.stage == stage) last.end = next
                else segments.add(StageSegment(t, next, stage))
                t = next
            }
            val samples = ArrayList<Pair<Long, Int>>()
            var b = s - 60
            // A restless lead-in, one asleep block of 1...44 epochs, then anything.
            val leadEnd = s + rnd(1200)
            var block = 0
            while (b < e + 60) {
                var kind = rnd(10)   // 0-3: that state, 4-8: asleep, 9: no samples
                var length = 1 + rnd(44)
                if (b < leadEnd) {
                    kind = if (rnd(5) == 4) 9 else rnd(4)
                    length = 1 + rnd(8)
                } else if (block == 0) {
                    kind = 4
                    block = 1
                }
                val stop = b + 30 * length
                while (b < stop) {
                    if (kind != 9) samples.add(b to (if (kind >= 4) 2 else kind))
                    b += 7 + rnd(20)
                }
            }
            val out = SleepBandOnset.refine(DetectedSleep(s, e, -1.0, segments, null, null), samples)
            val body = out.stages.joinToString(" ") { "${it.start - s}-${it.end - s}${it.stage.take(1)}" }
            val eff = if (out.efficiency < 0) -1L else (out.efficiency * 1_000_000).roundToLong()
            "$c $eff $body"
        }
        assertEquals(swiftOracle, actual)
    }

    private val swiftOracle = listOf(
        "0 441244 0-720w 720-780l 780-1515w 1515-1635l 1635-2115d 2115-2604l",
        "1 790880 0-30w 30-180l 180-810w 810-960d 960-1020r 1020-1080w 1080-1140r 1140-1590d 1590-2190l 2190-2760r 2760-3060d 3060-3443l",
        "2 -1 0-454w 454-784d 784-1024w 1024-1052r",
        "3 390863 0-300w 300-360d 360-720w 720-900l 900-1020d 1020-1800w 1800-2340l 2340-2364d",
        "4 789089 0-120w 120-150r 150-750w 750-1340l 1340-1370w 1370-1850l 1850-1880r 1880-1970l 1970-2720r 2720-3320d 3320-3556l",
        "5 570845 0-180l 180-330w 330-420l 420-600w 600-1500d 1500-2040w 2040-2070l 2070-2460w 2460-2936l",
        "6 856195 0-180r 180-360w 360-485d 485-660r 660-810w 810-900d 900-960w 960-2105d 2105-2405r 2405-2712l",
        "7 461171 0-210w 210-300d 300-1380w 1380-1530d 1530-2040l 2040-2160d 2160-2580l 2580-2940r 2940-3030l 3030-3773w",
        "8 -1 0-199l 199-439w 439-709r 709-1069d 1069-1149l",
        "9 621560 0-60r 60-390d 390-750w 750-810d 810-1110w 1110-1260d 1260-1744l",
        "10 469043 0-545w 545-690d 690-1080w 1080-1805d 1805-1985w 1985-2345l 2345-2765w 2765-3035d 3035-3198w",
        "11 -1 0-480r 480-900l 900-1530w 1530-2370d 2370-2610l 2610-2820d 2820-3240r 3240-3300w 3300-3409l",
        "12 680659 0-179r 179-780w 780-929l 929-1169d 1169-1289l 1289-1499r 1499-1882l",
        "13 -1 0-450w 450-840d 840-930w 930-1169d",
        "14 543554 0-90w 90-93d 93-690w 690-1053r 1053-1563l 1563-2163w 2163-2793r 2793-3003d 3003-3157w",
        "15 -1 0-240w 240-270l 270-690d 690-1110w 1110-1350l 1350-1680w 1680-1931d",
        "16 -1 0-480w 480-630r 630-1314w",
        "17 421222 0-30l 30-1110w 1110-1290d 1290-1680r 1680-1866l",
        "18 700967 0-630w 630-953d 953-1103r 1103-1493w 1493-2693d 2693-3263l 3263-3411r",
        "19 -1 0-480r 480-570l 570-960w 960-1320l 1320-1383r",
        "20 521981 0-660w 660-1788l 1788-2161w",
        "21 -1 0-150w 150-480r 480-630d 630-660w 660-810d 810-1050r 1050-1320l 1320-1830r 1830-2430l 2430-2490r 2490-2515l",
        "22 -1 0-54r 54-264d 264-504l 504-1014d 1014-1764w 1764-2154d 2154-2405w",
        "23 -1 0-420l 420-1500d 1500-1950l 1950-2040r 2040-2340l 2340-2580w 2580-3060d 3060-3570r 3570-3727l",
        "24 759841 0-120l 120-210w 210-1045l 1045-1225r 1225-1585l 1585-1645w 1645-1675l 1675-2007w",
        "25 480213 0-360d 360-540w 540-900r 900-1530w 1530-1890l 1890-2249w",
        "26 -1 0-260w 260-740r 740-1124w",
        "27 -1 0-180l 180-810d 810-1050l 1050-1317r",
        "28 -1 0-421d 421-781w 781-1111r 1111-1471l 1471-2071r 2071-2101d 2101-3523w",
        "29 -1 0-360w 360-420d 420-1170r 1170-1770l 1770-1980d 1980-2519w",
        "30 479975 0-612w 612-630r 630-870w 870-930d 930-1140w 1140-1362d 1362-1632r 1632-1722d 1722-2292r 2292-2892w 2892-3196l",
        "31 -1 0-150l 150-570d 570-900l 900-1290r 1290-1710l 1710-2040d 2040-2610w 2610-3090l 3090-3255d",
        "32 877751 0-150w 150-592r 592-922d 922-1227r",
        "33 803220 0-240w 240-450l 450-690w 690-1020d 1020-1050r 1050-1230w 1230-1740r 1740-3270l 3270-3354d",
        "34 519143 0-90w 90-180r 180-720w 720-797l 797-810r 810-1050w 1050-1097r 1097-1307w 1307-1817d 1817-1847r 1847-2387d 2387-2867w 2867-3377r 3377-3500w",
        "35 735796 0-270w 270-360l 360-450r 450-600d 600-780w 780-1650r 1650-2820d 2820-3221w",
        "36 670679 0-578w 578-728l 728-2108d 2108-2588r 2588-2978w 2978-3308d 3308-3489w",
        "37 206540 0-870w 870-1230l 1230-1743w",
        "38 904306 0-180w 180-540l 540-1770r 1770-1881d",
        "39 291157 0-660w 660-750d 750-1410w 1410-2130d 2130-2782w",
        "40 636435 0-150w 150-390d 390-780w 780-961r 961-1561l 1561-1831d 1831-2221w 2221-2558r",
        "41 555705 0-120w 120-270r 270-840w 840-1320l 1320-1350w 1350-1410d 1410-2010l 2010-2370r 2370-2970w 2970-2971r",
        "42 -1 0-137l 137-377d 377-767r 767-1067l 1067-1337w 1337-2154r",
        "43 -1 0-30l 30-240w 240-840d 840-900w 900-1305l",
        "44 443044 0-180d 180-1285w 1285-1984r",
        "45 432502 0-150w 150-330r 330-960w 960-1020l 1020-1680w 1680-1830r 1830-2040l 2040-2580w 2580-3489l",
        "46 -1 0-509d 509-749w 749-899r 899-1109l 1109-1349d 1349-1379r 1379-1899w",
        "47 -1 0-360l 360-390d 390-1320l 1320-1560d 1560-1950r 1950-2820l 2820-3000r 3000-3390w 3390-3616d",
        "48 678068 0-270w 270-330r 330-480w 480-706d 706-766w 766-946d 946-1491r",
        "49 -1 0-420d 420-510l 510-1020w 1020-1710l 1710-2059w",
        "50 263591 0-180r 180-360w 360-646d 646-780r 780-2746w 2746-2956l 2956-3316w 3316-3403r",
        "51 -1 0-150r 150-600w 600-960r 960-990w 990-1290l 1290-1680w 1680-1950r 1950-2220w 2220-2430l 2430-2490r 2490-2727w",
        "52 816724 0-150d 150-270w 270-525d 525-945l 945-1485d 1485-1545w 1545-1575l 1575-1725w 1725-2145l 2145-2295w 2295-2619l",
        "53 -1 0-570w 570-870l 870-1440r 1440-1800d 1800-1960r",
        "54 545101 0-498w 498-660d 660-1050w 1050-1098d 1098-1608l 1608-2028d 2028-2508r 2508-2568w 2568-2628l 2628-3082w",
        "55 657795 0-90w 90-300r 300-690w 690-840d 840-1260w 1260-1800d 1800-2550r 2550-2630l",
        "56 832277 0-270w 270-708d 708-1368r 1368-1548w 1548-1638l 1638-2208d 2208-2683r",
        "57 489838 0-390w 390-420d 420-870w 870-1020l 1020-1410w 1410-1860l 1860-1920d 1920-2411r",
        "58 -1 0-144r 144-774l 774-1344r 1344-1524l 1524-2334w 2334-2844r 2844-3227l",
        "59 -1 0-630w 630-1050r 1050-1290d 1290-1320w 1320-1710d 1710-1960w",
    )
}
