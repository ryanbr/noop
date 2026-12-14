import XCTest
import WhoopProtocol
@testable import StrandAnalytics

/// The frozen 5-minute nightly HRV window: SWS present, no SWS (pre-wake fallback), short night.
final class NightlyHRVWindowTests: XCTestCase {
    private let t0 = 1_797_200_000

    /// Beats at 1 s spacing, alternating ±a ms around 1000 ms: RMSSD of the clean series is 2a.
    private func beats(from: Int, to: Int, a: Int) -> [RRInterval] {
        (from..<to).map { RRInterval(ts: $0, rrMs: 1000 + ($0 % 2 == 0 ? a : -a), srcChannel: nil) }
    }

    func testDefaultOff() { XCTAssertFalse(NightlyHRVWindow.enabled) }

    func testSWSPresentUsesTheWindowCentredInTheLastDeepBlock() {
        let end = t0 + 8 * 3600
        let stages = [
            StageSegment(start: t0, end: t0 + 3600, stage: "light"),
            StageSegment(start: t0 + 3600, end: t0 + 5400, stage: "deep"),        // earlier deep
            StageSegment(start: t0 + 5400, end: t0 + 14_400, stage: "rem"),
            StageSegment(start: t0 + 14_400, end: t0 + 15_600, stage: "deep"),   // LAST deep, 20 min
            StageSegment(start: t0 + 15_600, end: t0 + 15_700, stage: "deep"),   // later but < 5 min
            StageSegment(start: t0 + 15_700, end: end, stage: "light"),
        ]
        // Different RMSSD inside the last deep block (a=20 → 40 ms) vs everywhere else (a=5 → 10 ms).
        let rr = beats(from: t0, to: t0 + 14_400, a: 5) + beats(from: t0 + 14_400, to: t0 + 15_600, a: 20)
            + beats(from: t0 + 15_600, to: end, a: 5)
        let r = NightlyHRVWindow.evaluate(rr: rr, stages: stages, sessionStart: t0, sessionEnd: end)!
        XCTAssertEqual(r.source, .lastDeep)
        XCTAssertEqual(r.start, t0 + 14_850)            // centre 15_000 − 150
        XCTAssertEqual(r.end - r.start, 300)
        XCTAssertEqual(r.rmssd, 40, accuracy: 1e-9)
        XCTAssertTrue(r.logLine.hasPrefix("nightly-hrv window=lastDeep"))
    }

    func testNoSWSFallsBackToTheFinalPreWakeFiveMinutes() {
        let end = t0 + 6 * 3600
        let stages = [StageSegment(start: t0, end: t0 + 3600, stage: "light"),
                      StageSegment(start: t0 + 3600, end: t0 + 3800, stage: "deep"),   // too short to count
                      StageSegment(start: t0 + 3800, end: end, stage: "rem")]
        let rr = beats(from: t0, to: end - 300, a: 5) + beats(from: end - 300, to: end, a: 15)
        let r = NightlyHRVWindow.evaluate(rr: rr, stages: stages, sessionStart: t0, sessionEnd: end)!
        XCTAssertEqual(r.source, .preWake)
        XCTAssertEqual(r.start, end - 300)
        XCTAssertEqual(r.rmssd, 30, accuracy: 1e-9)
    }

    func testShortNightGivesNil() {
        let end = t0 + 240
        XCTAssertNil(NightlyHRVWindow.evaluate(rr: beats(from: t0, to: end, a: 10), stages: [],
                                               sessionStart: t0, sessionEnd: end))
    }

    func testSparseWindowGivesNilRatherThanAValueFromAGap() {
        let end = t0 + 3600
        // Only 100 s of beats in the final 5 minutes: < 60% coverage.
        let rr = beats(from: end - 100, to: end, a: 10)
        XCTAssertNil(NightlyHRVWindow.evaluate(rr: rr, stages: [], sessionStart: t0, sessionEnd: end))
    }
}
