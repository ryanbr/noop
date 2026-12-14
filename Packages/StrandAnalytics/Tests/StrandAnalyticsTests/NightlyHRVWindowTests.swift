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

    /// ≥200 clean NN: 150 beats at 2 s spacing (RR ~1.9 s) cover 285 s (> 60%) but are too few beats.
    func testFewerThan200BeatsGivesNilEvenWithCoverage() {
        let end = t0 + 3600
        let rr = stride(from: end - 300, to: end, by: 2).map {
            RRInterval(ts: $0, rrMs: 1900 + (($0 / 2) % 2 == 0 ? 10 : -10), srcChannel: nil)
        }
        XCTAssertNil(NightlyHRVWindow.evaluate(rr: rr, stages: [], sessionStart: t0, sessionEnd: end))
    }

    private func result(_ rmssd: Double, _ source: NightlyHRVWindow.Source, lowQuality: Bool = false) -> NightlyHRVWindow.Result {
        NightlyHRVWindow.Result(rmssd: rmssd, source: source, start: 0, end: 300, beats: 300, lowQuality: lowQuality)
    }

    /// Okafor: lastDeep and preWake are not interchangeable. A night whose type is not the history's
    /// strict majority gets no z, so a type flip cannot inject a fake swing.
    func testTypeFlipAgainstTheBaselineGivesNil() {
        let deepHistory = (0..<10).map { _ in result(60, .lastDeep) as NightlyHRVWindow.Result? }
        XCTAssertNotNil(NightlyHRVWindow.lnZScore(tonight: result(60, .lastDeep), history: deepHistory))
        XCTAssertNil(NightlyHRVWindow.lnZScore(tonight: result(35, .preWake), history: deepHistory))
        let tied = (0..<10).map { i in result(60, i % 2 == 0 ? .lastDeep : .preWake) as NightlyHRVWindow.Result? }
        XCTAssertNil(NightlyHRVWindow.lnZScore(tonight: result(60, .lastDeep), history: tied), "no strict majority")
    }

    /// The baseline uses only same-type nights: mixed-in preWake nights (lower RMSSD) do not move it.
    func testBaselineUsesOnlySameTypeNights() {
        var mixed = (0..<8).map { i in result(60 + Double(i % 3), .lastDeep) as NightlyHRVWindow.Result? }
        mixed += [result(30, .preWake), result(30, .preWake)]
        let pure = Array(mixed.prefix(8)) + [nil, nil]
        XCTAssertEqual(NightlyHRVWindow.lnZScore(tonight: result(61, .lastDeep), history: mixed)!,
                       NightlyHRVWindow.lnZScore(tonight: result(61, .lastDeep), history: pure)!, accuracy: 1e-12)
    }

    /// Ravi: with LT on, the window goes through the same LT clean as the baseline nights, and an LT
    /// low-quality night is excluded from the baseline.
    func testArtifactCorrectionUsesTheLTPathAndExcludesLowQualityNights() {
        let end = t0 + 3600
        var rr = beats(from: end - 300, to: end, a: 10)
        // Split every 20th beat in two (extra beats, ~5% of the window): LT merges them back.
        var withExtras: [RRInterval] = []
        for (i, b) in rr.enumerated() {
            if i % 20 == 10 {
                withExtras += [RRInterval(ts: b.ts, rrMs: b.rrMs * 4 / 10, srcChannel: nil),
                               RRInterval(ts: b.ts, rrMs: b.rrMs * 6 / 10, srcChannel: nil)]
            } else { withExtras.append(b) }
        }
        rr = withExtras
        let lt = NightlyHRVWindow.evaluate(rr: rr, stages: [], sessionStart: t0, sessionEnd: end, artifactCorrection: true)!
        let expected = HRVAnalyzer.cleanRRGapAware(HRVAnalyzer.correctArtifacts(rr.map { Double($0.rrMs) }).rr)
        XCTAssertEqual(lt.rmssd, HRVAnalyzer.rmssdGapAware(expected.nn, expected.contiguous)!, accuracy: 1e-12,
                       "same LT → gap-aware clean path as the baseline")
        let off = NightlyHRVWindow.evaluate(rr: rr, stages: [], sessionStart: t0, sessionEnd: end)!
        XCTAssertFalse(off.lowQuality, "lowQuality is only ever set with LT on")
        var hist = (0..<10).map { _ in result(60, .lastDeep) as NightlyHRVWindow.Result? }
        hist[9] = result(20, .lastDeep, lowQuality: true)
        let clean = Array(hist.prefix(9)) + [nil]
        XCTAssertEqual(NightlyHRVWindow.lnZScore(tonight: result(60, .lastDeep), history: hist)!,
                       NightlyHRVWindow.lnZScore(tonight: result(60, .lastDeep), history: clean)!, accuracy: 1e-12)
    }

    func testNilRateLineFlagsPreWakeOnlyEvidenceAboveThirtyPercent() {
        let d = result(60, .lastDeep), p = result(40, .preWake)
        let low: [(result: NightlyHRVWindow.Result?, z: Double?)] = [(d, 0.1), (d, 0.2), (p, nil), (d, 0.0)]
        XCTAssertEqual(NightlyHRVWindow.nilRateLine(nights: low),
                       "nightly-hrv nil-rate nights=4 zNil=1 rate=0.25 lastDeep=3 preWake=1 preWakeOnlyEvidence=false")
        let high: [(result: NightlyHRVWindow.Result?, z: Double?)] = [(d, 0.1), (p, nil), (nil, nil)]
        XCTAssertTrue(NightlyHRVWindow.nilRateLine(nights: high).hasSuffix("preWakeOnlyEvidence=true"))
        XCTAssertTrue(NightlyHRVWindow.nilRateLine(nights: []).contains("rate=0.00"))
    }
}
