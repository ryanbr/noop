import XCTest
@testable import StrandAnalytics

/// Phase 3 ln-RMSSD z-score (default OFF). Synthetic series: cold start, outlier, step, drift, LT exclusion.
final class HRVReadinessLnZTests: XCTestCase {
    private var s: UInt64 = 11
    private func g() -> Double {
        s = s &* 6364136223846793005 &+ 1442695040888963407; let u1 = max(Double(s >> 11) / Double(1 << 53), 1e-12)
        s = s &* 6364136223846793005 &+ 1442695040888963407
        return (-2 * log(u1)).squareRoot() * cos(2 * .pi * Double(s >> 11) / Double(1 << 53))
    }
    private func series(_ n: Int, _ f: (Int) -> Double) -> [Double?] { (0..<n).map { exp(log(f($0)) + 0.08 * g()) } }
    private func z(_ h: [Double?], _ t: Double, _ lq: [Bool]? = nil) -> Double {
        HRVReadiness.lnZScore(tonight: t, history: h, lowQuality: lq)!
    }

    func testDefaultOff() { XCTAssertFalse(HRVReadiness.lnZScoreEnabled) }

    func testColdStartNeedsFourValidPriorNights() {
        XCTAssertNil(HRVReadiness.lnZScore(tonight: 60, history: [60, 61, 59]))
        XCTAssertNil(HRVReadiness.lnZScore(tonight: 60, history: [60, 61, nil, 59, 400]))
        XCTAssertNotNil(HRVReadiness.lnZScore(tonight: 60, history: [60, 61, 59, 62]))
        XCTAssertNil(HRVReadiness.lnZScore(tonight: nil, history: [60, 61, 59, 62]))
    }

    func testNormalNightAndSingleOutlier() {
        let base = series(60) { _ in 60 }
        XCTAssertLessThan(abs(z(base, 60)), 1.5)
        XCTAssertLessThan(z(base, 35), -3)
        var withOutlier = base; withOutlier[59] = 35
        XCTAssertLessThan(abs(z(withOutlier, 60)), 1.5)   // one bad night barely moves the next z
    }

    func testStepChangeFlagsThenAdapts() {
        var step = series(60) { _ in 60 }; var zs: [Double] = []
        for _ in 0..<10 { let t = 45 * exp(0.08 * g()); zs.append(z(step, t)); step.append(t) }
        XCTAssertLessThan(zs[0], -2)
        XCTAssertGreaterThan(zs[9], zs[0] / 2)   // the 7-night mean adapts to a sustained level
    }

    func testSlowDriftStaysNearZero() {
        let drift = series(61) { 50 * pow(1.005, Double($0)) }
        XCTAssertLessThan(abs(z(Array(drift.dropLast()), drift.last!!)), 1.5)
    }

    func testLowQualityNightsExcludedOnlyWhenFlagsGiven() {
        var h = series(60) { _ in 60 }; h[57] = 20; h[58] = 20; h[59] = 20
        let flags = (0..<60).map { $0 >= 57 }
        XCTAssertGreaterThan(z(h, 60), 1.5)
        XCTAssertLessThan(abs(z(h, 60, flags)), 1.5)
    }

    /// Ravi: tonight must not sit in its own baseline. z is recomputed by hand from PRIOR nights only.
    func testNoLeakageTonightExcludedFromBaseline() {
        let h: [Double?] = [50, 52, 48, 51, 49, 53, 50, 47, 52, 50]
        let t = 90.0
        let ell = h.map { log($0!) }
        let mean7 = ell.suffix(7).reduce(0, +) / 7
        let m = ell.reduce(0, +) / Double(ell.count)
        let sd = (ell.map { ($0 - m) * ($0 - m) }.reduce(0, +) / Double(ell.count - 1)).squareRoot()
        XCTAssertEqual(z(h, t), (log(t) - mean7) / sd, accuracy: 1e-12)
        // A leaked baseline (tonight appended) would pull z toward 0.
        let leaked = HRVReadiness.lnZScore(tonight: t, history: h + [t])!
        XCTAssertGreaterThan(z(h, t), leaked)
    }

    /// Mara: golden outputs of evaluate() captured from the PRE-extraction HRVReadiness.swift (standalone
    /// swiftc, old vs new builds byte-identical). The lnBand refactor must not move any of them.
    func testEvaluateGoldenBeforeAndAfterLnBandExtraction() {
        func ser(_ n: Int, _ f: (Int) -> Double?) -> [Double?] { (0..<n).map { f($0) } }
        let cases: [([Double?], ReadinessTier, Double, Double, Double, Bool)] = [
            (ser(14) { _ in 60 }, .normal, 60.000000000000, 59.999999970000, 60.000000030000, false),
            (ser(40) { 40 + Double($0) }, .primed, 75.973672810455, 59.643601850664, 68.486503662779, false),
            (ser(75) { 55 + 12 * sin(Double($0) / 3) }, .suppressed, 45.497574606455, 49.735746501545, 58.265694509940, true),
            (ser(70) { $0 < 60 ? 65 + 5 * cos(Double($0)) : 42 }, .suppressed, 42.000000000000, 55.430501874857, 65.780573431900, false),
            (ser(30) { $0 % 4 == 0 ? nil : 50 + Double($0 % 7) }, .normal, 52.671991546956, 51.860258910524, 53.902300381755, true),
        ]
        for (series, tier, b7, lo, hi, watch) in cases {
            let r = HRVReadiness.evaluate(avgHrv: series)!
            XCTAssertEqual(r.tier, tier)
            XCTAssertEqual(r.baseline7Ms, b7, accuracy: 1e-9)
            XCTAssertEqual(r.normalLowMs, lo, accuracy: 1e-9)
            XCTAssertEqual(r.normalHighMs, hi, accuracy: 1e-9)
            XCTAssertEqual(r.overreachingWatch, watch)
        }
    }

    func testEvaluateUnchangedByLnBandExtraction() {
        // evaluate() and lnZScore share lnBand; evaluate keeps its 14-night gate.
        XCTAssertNil(HRVReadiness.evaluate(avgHrv: Array(repeating: 60, count: 13)))
        XCTAssertNotNil(HRVReadiness.evaluate(avgHrv: Array(repeating: 60, count: 14)))
    }
}
