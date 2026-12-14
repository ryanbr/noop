import XCTest
@testable import StrandAnalytics

/// Lipponen–Tarvainen correction (default OFF). Pins the flag-off identity, the correction of each
/// artifact class on a seeded synthetic series, and the low-quality flag keying on detected artifacts.
final class HRVArtifactCorrectionTests: XCTestCase {
    private struct LCG { var s: UInt64
        mutating func next() -> Double { s = s &* 6364136223846793005 &+ 1442695040888963407; return Double(s >> 11) / Double(1 << 53) } }

    private func truth(_ n: Int = 4000) -> [Double] {
        var r = LCG(s: 42)
        return (0..<n).map { k in
            let g = (-2 * log(max(r.next(), 1e-12))).squareRoot() * cos(2 * .pi * r.next())
            return 950 + 40 * sin(Double(k) / 4) + 60 * sin(Double(k) / 300) + 12 * g
        }
    }

    func testFlagOffIsIdenticalToCleanRR() {
        let t = truth()
        XCTAssertEqual(HRVAnalyzer.cleanRR(t), HRVAnalyzer.cleanRR(t, artifactCorrection: false))
    }

    /// REGRESSION ONLY, not accuracy evidence: seeded white-noise synthetic RR. Pins today's behaviour so a
    /// change to the classifier shows up; it says nothing about real-night accuracy (board, Okafor).
    func testRegressionSyntheticExtraBeatsMergedBack() {
        let t = truth()
        var rr: [Double] = []
        for (i, v) in t.enumerated() { if i % 50 == 25 { rr += [v * 0.4, v * 0.6] } else { rr.append(v) } }   // 2% extra
        let injected = 80   // 4000 / 50 beats each split in two: input = 4000 + 80 = 4080
        XCTAssertEqual(rr.count, t.count + injected)
        let truthRmssd = HRVAnalyzer.rmssdRaw(t)!
        let lt = HRVAnalyzer.rmssdRaw(HRVAnalyzer.cleanRR(rr, artifactCorrection: true))!
        XCTAssertLessThan(abs(lt - truthRmssd) / truthRmssd, 0.05)
        // NOT "LT beats Malik on RMSSD": on this injection Malik lands 0.40 ms off vs LT 0.53 ms only by
        // discarding 319 of 4080 beats (8%), while LT restores the series. Pin what LT actually does instead.
        // Bounds relative to the INJECTED count, not fitted to an observed run:
        // Malik drops at least both halves of every split beat (2 × injected).
        XCTAssertGreaterThanOrEqual(rr.count - HRVAnalyzer.cleanRR(rr).count, 2 * injected)
        let c = HRVAnalyzer.correctArtifacts(rr)
        // LT merges at least 90% of the injected extras back, and keeps the series length within 1%.
        XCTAssertGreaterThanOrEqual(c.counts["extra", default: 0], injected * 9 / 10)
        XCTAssertGreaterThanOrEqual(Double(c.rr.count), Double(rr.count - injected) * 0.99)
        XCTAssertLessThanOrEqual(Double(c.rr.count), Double(rr.count - injected) * 1.01)
        // Regression pin (seeded input, literature constants): change these only with a reason.
        XCTAssertEqual(c.counts, ["extra": 79, "ectopic": 20, "longShort": 9])
    }

    func testMissedBeatIsSplit() {
        let t = truth()
        var rr = t; rr.replaceSubrange(1000...1001, with: [t[1000] + t[1001]])
        let c = HRVAnalyzer.correctArtifacts(rr)
        XCTAssertGreaterThan(c.counts["missed", default: 0], 0)
        XCTAssertEqual(c.rr.count, t.count, accuracy: 2)
    }

    func testLowQualityKeysOnDetectedArtifactFraction() {
        let clean = HRVAnalyzer.correctArtifacts(truth())
        XCTAssertFalse(clean.lowQuality)
        XCTAssertLessThanOrEqual(clean.artifactFraction, clean.correctedFraction)
        var rr: [Double] = []
        for (i, v) in truth().enumerated() { if i % 10 == 5 { rr += [v * 0.4, v * 0.6] } else { rr.append(v) } }   // ~10% extra
        XCTAssertTrue(HRVAnalyzer.correctArtifacts(rr).lowQuality)
    }

    func testShortSeriesUnchanged() {
        XCTAssertEqual(HRVAnalyzer.correctArtifacts([800, 810, 790]).rr, [800, 810, 790])
    }
}
