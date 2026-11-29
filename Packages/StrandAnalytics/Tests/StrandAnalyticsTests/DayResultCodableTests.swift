import XCTest
import WhoopStore
@testable import StrandAnalytics

/// #1538. `DayResult` is what the on-disk day-scan cache persists, so a round trip through a binary property
/// list must hand back exactly what went in, Doubles included, or a warm re-score would differ from a cold one.
final class DayResultCodableTests: XCTestCase {

    private func fixture(nightlySkinTempC: Double? = 33.456789012345678) -> AnalyticsEngine.DayResult {
        let stages = [StageSegment(start: 100, end: 200, stage: "light"),
                      StageSegment(start: 200, end: 300, stage: "deep")]
        let session = SleepSession(start: 100, end: 300, efficiency: 0.1 + 0.2, stages: stages,
                                   restingHR: 51, avgHRV: 61.0000000001, hrOnly: true)
        let cached = CachedSleepSession(startTs: 100, endTs: 300, efficiency: 0.93, restingHr: 51,
                                        avgHrv: 61.5, stagesJSON: AnalyticsEngine.encodeStages(stages),
                                        userEdited: false, startTsAdjusted: nil, stagingSparse: true,
                                        deviceId: "dev-1")
        let daily = DailyMetric(day: "2026-11-27", totalSleepMin: 431.25, efficiency: 0.93, deepMin: 80,
                                remMin: 95.5, lightMin: 255.75, disturbances: 3, restingHr: 51,
                                avgHrv: 61.5, recovery: 74.25, strain: 11.8, exerciseCount: 1,
                                skinTempC: 33.4, sleepHrOnly: false)
        var funnel = WorkoutDetector.DetectionFunnel()
        funnel.hrSamples = 1234; funnel.restingHR = 52.5; funnel.kept = 1; funnel.meanRunS = 410
        let workout = ExerciseSession(start: 1_000, end: 2_000, avgHR: 131.333333333333, peakHR: 160,
                                      strain: 9.1, durationS: 1_000, zoneTimePct: [0: 10, 2: 55.5, 4: 34.5],
                                      avgHRRPct: 61.2, hrmax: 187, hrmaxSource: "tanaka",
                                      caloriesKcal: 250.5, caloriesKJ: nil, hrCoveragePct: 97.5)
        return AnalyticsEngine.DayResult(
            daily: daily, sleepSessions: [session], cachedSleep: [cached], workouts: [workout],
            recovery: 74.25, strain: 11.8, nightlySkinTempC: nightlySkinTempC, restScore: 82.5,
            chargeConfidence: .solid, effortConfidence: .calibrating, restConfidence: .building,
            sessionMotionByStart: [100: [0.5, 0.25, 0.125]], sessionSleepStateByStart: [100: [0, 1, 2]],
            chargeDrivers: [ChargeDriver(label: "Resting heart rate", deltaPoints: -3, valueText: "58 bpm",
                                         baselineText: "61 bpm baseline", verdict: "below baseline")],
            skinTempRelative: SkinTempRelative(deviationC: 0.4, tier: .warmer),
            detectionFunnel: funnel,
            mainNightBlocks: [SleepStageTotals.NightBlock(start: 100, end: 300)])
    }

    private func roundTrip(_ r: AnalyticsEngine.DayResult) throws -> AnalyticsEngine.DayResult {
        let enc = PropertyListEncoder()
        enc.outputFormat = .binary
        return try PropertyListDecoder().decode(AnalyticsEngine.DayResult.self, from: enc.encode(r))
    }

    func testRoundTripIsBitExact() throws {
        let original = fixture()
        let back = try roundTrip(original)
        XCTAssertEqual(back, original)
        // `==` on a Double treats 0.1+0.2 and a one-ulp neighbour as different, but says nothing about
        // -0.0 or NaN, so the bit patterns are compared directly as well.
        XCTAssertEqual(back.sleepSessions[0].efficiency.bitPattern, original.sleepSessions[0].efficiency.bitPattern)
        XCTAssertEqual(back.sleepSessions[0].avgHRV?.bitPattern, original.sleepSessions[0].avgHRV?.bitPattern)
        XCTAssertEqual(back.workouts[0].avgHR.bitPattern, original.workouts[0].avgHR.bitPattern)
        XCTAssertEqual(back.nightlySkinTempC?.bitPattern, original.nightlySkinTempC?.bitPattern)
        XCTAssertEqual(back.sessionMotionByStart[100]?.map(\.bitPattern),
                       original.sessionMotionByStart[100]?.map(\.bitPattern))
        XCTAssertNil(back.workouts[0].caloriesKJ)
    }

    func testNaNAndNegativeZeroSurvive() throws {
        // The canonical quiet NaN survives bit for bit. A NaN carrying a payload does not (the plist
        // encoder canonicalises it to this one), which is harmless: no score reads a NaN payload.
        let nanBack = try roundTrip(fixture(nightlySkinTempC: .nan))
        XCTAssertEqual(nanBack.nightlySkinTempC?.bitPattern, Double.nan.bitPattern)
        let payloadNaN = Double(bitPattern: 0x7FF8_0000_0000_0001)
        XCTAssertTrue(try roundTrip(fixture(nightlySkinTempC: payloadNaN)).nightlySkinTempC?.isNaN ?? false)
        let negZeroBack = try roundTrip(fixture(nightlySkinTempC: -0.0))
        XCTAssertEqual(negZeroBack.nightlySkinTempC?.bitPattern, (-0.0).bitPattern)
    }
}
