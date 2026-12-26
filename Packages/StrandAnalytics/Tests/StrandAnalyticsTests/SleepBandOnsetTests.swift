import XCTest
@testable import StrandAnalytics
import WhoopProtocol

/// "Use the strap's sleep onset" (Refs #271): before the strap's own persistent onset, time it did not
/// score asleep becomes wake. Kotlin twin: `SleepBandOnsetTest`, which also holds the cross-platform oracle.
final class SleepBandOnsetTests: XCTestCase {
    /// Deliberately off the wall-clock 30 s grid.
    private let start = 1_000
    private let end = 1_000 + 80 * 30

    /// One sample inside each listed epoch of the session grid.
    private func band(_ runs: [(ClosedRange<Int>, Int)]) -> [(ts: Int, state: Int)] {
        runs.flatMap { epochs, state in epochs.map { (ts: start + $0 * 30 + 5, state: state) } }
    }

    /// Offsets from `start`.
    private func seg(_ from: Int, _ to: Int, _ stage: String) -> StageSegment {
        StageSegment(start: start + from, end: start + to, stage: stage)
    }

    private func refine(_ segments: [StageSegment], _ state: [(ts: Int, state: Int)]) -> [StageSegment] {
        SleepBandOnset.refine(segments, start: start, end: end, bandSleepState: state)
    }

    private var allLight: [StageSegment] { [seg(0, 2400, "light")] }

    func testLeadingStillAndWakeEpochsBecomeWake() {
        let state = band([(0...9, 1), (10...12, 0), (13...14, 3), (15...39, 2), (40...79, 1)])
        XCTAssertEqual(refine(allLight, state), [seg(0, 450, "wake"), seg(450, 2400, "light")])
    }

    func testAnEpochTheStrapScoredAsleepBeforeTheOnsetIsKept() {
        let state = band([(0...4, 0), (5...7, 2), (8...9, 1), (10...29, 2)])
        XCTAssertEqual(refine(allLight, state),
                       [seg(0, 150, "wake"), seg(150, 240, "light"), seg(240, 300, "wake"),
                        seg(300, 2400, "light")])
    }

    func testUnknownEpochsAreKept() {
        let state = band([(0...3, 1), (7...9, 1), (10...29, 2)])
        XCTAssertEqual(refine(allLight, state),
                       [seg(0, 120, "wake"), seg(120, 210, "light"), seg(210, 300, "wake"),
                        seg(300, 2400, "light")])
    }

    func testNineteenAsleepEpochsAreNotAnOnsetAndTwentyAre() {
        XCTAssertEqual(refine(allLight, band([(0...4, 0), (5...23, 2), (24...40, 1)])), allLight)
        XCTAssertEqual(refine(allLight, band([(0...4, 0), (5...24, 2), (25...40, 1)])),
                       [seg(0, 150, "wake"), seg(150, 2400, "light")])
    }

    func testAnEpochWithoutASampleBreaksTheRun() {
        XCTAssertEqual(refine(allLight, band([(0...4, 0), (5...14, 2), (16...25, 2)])), allLight)
    }

    func testTheLastSampleInsideAnEpochWins() {
        let state = [(ts: start + 20, state: 0), (ts: start + 2, state: 2)] + band([(1...20, 2)])
        XCTAssertEqual(refine(allLight, state), [seg(0, 30, "wake"), seg(30, 2400, "light")])
    }

    func testEmptyBandAndNoOnsetAreIdentical() {
        let segments = [seg(0, 95, "wake"), seg(95, 2400, "deep")]
        XCTAssertEqual(refine(segments, []), segments)
        XCTAssertEqual(refine(segments, band([(0...79, 1)])), segments)
    }

    func testBoundsAndEverythingAfterTheOnsetAreUnchanged() {
        let segments = [seg(0, 600, "light"), seg(600, 900, "deep"), seg(900, 1200, "wake"),
                        seg(1200, 2400, "rem")]
        let out = refine(segments, band([(0...9, 0), (10...29, 2), (30...79, 0)]))
        XCTAssertEqual(out, [seg(0, 300, "wake"), seg(300, 600, "light")] + segments.dropFirst())
        XCTAssertEqual(out.first?.start, start)
        XCTAssertEqual(out.last?.end, end)
    }

    func testASegmentBoundaryOffTheGridIsSplitAtExactEpochEdges() {
        let segments = [seg(0, 95, "light"), seg(95, 185, "rem"), seg(185, 2400, "deep")]
        let out = refine(segments, band([(0...1, 0), (2...2, 2), (3...5, 1), (6...25, 2)]))
        XCTAssertEqual(out, [seg(0, 60, "wake"), seg(60, 90, "light"), seg(90, 180, "wake"),
                             seg(180, 185, "rem"), seg(185, 2400, "deep")])
    }

    func testDisabledIsIdentity() {
        let state = band([(0...9, 0), (10...29, 2)])
        XCTAssertEqual(SleepBandOnset.apply(allLight, start: start, end: end, bandSleepState: state,
                                            enabled: false), allLight)
        XCTAssertNotEqual(SleepBandOnset.apply(allLight, start: start, end: end, bandSleepState: state,
                                               enabled: true), allLight)
    }

    func testTheSessionOverloadRecomputesEfficiencyOnly() {
        let session = SleepSession(start: start, end: end, efficiency: 1, stages: allLight,
                                   restingHR: 50, avgHRV: 60)
        let state = band([(0...14, 1), (15...39, 2)])
        let out = SleepBandOnset.refine(session, bandSleepState: state)
        XCTAssertEqual(out.efficiency, 1950.0 / 2400.0, accuracy: 1e-12)
        XCTAssertEqual(out.start, start)
        XCTAssertEqual(out.end, end)
        XCTAssertEqual(out.restingHR, 50)
        XCTAssertEqual(out.avgHRV, 60)
    }

    func testAnalyzeDayAppliesItOnlyWithTheToggleOn() throws {
        let day = "2026-07-27"
        let dayStart = AnalyticsEngine.dayStartUtcSeconds(day)
        // An active hour, then seven still hours at a low heart rate, then an active hour.
        let from = dayStart - 3 * 3600, still = from + 3600, up = still + 7 * 3600, to = up + 3600
        let hr = (from..<to).map { HRSample(ts: $0, bpm: $0 >= still && $0 < up ? 50 : 90) }
        let gravity = (from..<to).map { ts -> GravitySample in
            let moving = ts < still || ts >= up
            let x = moving && ts % 2 == 0 ? 0.7 : 0.0
            return GravitySample(ts: ts, x: x, y: 0, z: moving && ts % 2 == 0 ? 0.7 : 1.0)
        }
        let profile = UserProfile(weightKg: 75, heightCm: 178, age: 30, sex: "male")
        func scoreNight(_ state: [(ts: Int, state: Int)], _ enabled: Bool) -> AnalyticsEngine.DayResult {
            AnalyticsEngine.analyzeDay(day: day, hr: hr, rr: [], gravity: gravity, profile: profile,
                                       bandSleepState: state, useBandSleepOnset: enabled)
        }
        let detected = try XCTUnwrap(scoreNight([], false).sleepSessions.first)
        // The strap reads "still" for the first 30 minutes of the detected night, then "asleep".
        let onset = detected.start + 1800
        let state = stride(from: detected.start, to: detected.end, by: 10)
            .map { (ts: $0, state: $0 < onset ? 1 : 2) }

        let off = scoreNight(state, false)
        let on = scoreNight(state, true)
        let before = try XCTUnwrap(off.sleepSessions.first)
        let after = try XCTUnwrap(on.sleepSessions.first)
        XCTAssertEqual(after, SleepBandOnset.refine(before, bandSleepState: state))
        XCTAssertEqual(after.start, before.start)
        XCTAssertEqual(after.end, before.end)
        XCTAssertTrue(after.stages.filter { $0.start < onset }.allSatisfy { $0.stage == "wake" })
        XCTAssertLessThan(try XCTUnwrap(on.daily.totalSleepMin), try XCTUnwrap(off.daily.totalSleepMin))
        XCTAssertLessThan(after.efficiency, before.efficiency)
    }
}
