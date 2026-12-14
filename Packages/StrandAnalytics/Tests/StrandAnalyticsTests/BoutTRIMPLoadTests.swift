import XCTest
import WhoopProtocol
@testable import StrandAnalytics

/// Default-off bout-only Banister TRIMP feeding a 7/42-day ATL/CTL (board conditions pinned here).
final class BoutTRIMPLoadTests: XCTestCase {
    private let t0 = 1_797_200_000
    /// 1 Hz HR: 60 bpm all day, 150 bpm inside [t0+3600, t0+5400) (the bout) and ALSO 150 bpm in a
    /// non-bout stress spike [t0+7200, t0+7800).
    private func day() -> [HRSample] {
        (0..<10_800).map { s in
            let ts = t0 + s
            let hot = (3600..<5400).contains(s) || (7200..<7800).contains(s)
            return HRSample(ts: ts, bpm: hot ? 150 : 60)
        }
    }

    func testDefaultOff() { XCTAssertFalse(BoutTRIMPLoad.enabled) }

    func testTRIMPCountsOnlyBoutSamples() {
        let hr = day()
        let bout = [(start: t0 + 3600, end: t0 + 5400)]
        let got = BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: 50, maxHR: 190, sexF: false)!
        // Hand Banister: 30 min at x = (150−50)/140, male k 0.64, b 1.92.
        let x = 100.0 / 140.0
        XCTAssertEqual(got, 30 * x * 0.64 * exp(1.92 * x), accuracy: 1e-6)
        let noBouts = BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: [], restingHR: 50, maxHR: 190, sexF: false)!
        XCTAssertEqual(noBouts, 0, "the non-bout stress spike adds nothing")
    }

    func testFemaleCoefficientsAndUnknownInputsGiveNil() {
        let hr = day(), bout = [(start: t0 + 3600, end: t0 + 5400)]
        let x = 100.0 / 140.0
        XCTAssertEqual(BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: 50, maxHR: 190, sexF: true)!,
                       30 * x * 0.86 * exp(1.67 * x), accuracy: 1e-6)
        XCTAssertNil(BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: 50, maxHR: 190, sexF: nil),
                     "unset sex: nil, never a male default")
        XCTAssertNil(BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: nil, maxHR: 190, sexF: false))
        XCTAssertNil(BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: 50, maxHR: nil, sexF: false))
        XCTAssertNil(BoutTRIMPLoad.dailyTRIMP(hr: hr, bouts: bout, restingHR: 60, maxHR: 55, sexF: false))
    }

    private func d(_ i: Int, _ worn: Bool, _ trimp: Double?) -> BoutTRIMPLoad.Day {
        BoutTRIMPLoad.Day(day: "d\(i)", worn: worn, trimp: trimp)
    }

    func testEWMAMatchesHandComputationOnAWornSeries() {
        let loads = [50.0, 60, 40, 55, 45, 50, 50, 100, 0, 80]
        let pts = BoutTRIMPLoad.trainingLoad(days: loads.enumerated().map { d($0.offset, true, $0.element) })
        let aA = 1 - exp(-1.0 / 7), aC = 1 - exp(-1.0 / 42)
        var atl = loads.prefix(7).reduce(0, +) / 7, ctl = atl
        for x in loads.dropFirst(7) { atl += aA * (x - atl); ctl += aC * (x - ctl) }
        XCTAssertEqual(pts.last!.acute!, atl, accuracy: 1e-9)
        XCTAssertEqual(pts.last!.chronic!, ctl, accuracy: 1e-9)
        XCTAssertTrue(pts[5].lowConfidence, "still priming")
        XCTAssertFalse(pts[9].lowConfidence)
    }

    /// Ravi: a not-worn day is NOT a 0-load day. It carries the loads and is flagged; a worn rest day decays.
    func testNotWornGapIsFlaggedAndNotTreatedAsZero() {
        var days = (0..<10).map { d($0, true, 60) }
        days.append(d(10, false, nil))
        let pts = BoutTRIMPLoad.trainingLoad(days: days)
        XCTAssertEqual(pts[10].acute!, pts[9].acute!, accuracy: 1e-12, "carried, not decayed toward 0")
        XCTAssertTrue(pts[10].lowConfidence)
        var rest = (0..<10).map { d($0, true, 60) }
        rest.append(d(10, true, 0))
        let r = BoutTRIMPLoad.trainingLoad(days: rest)
        XCTAssertLessThan(r[10].acute!, r[9].acute!, "a worn rest day is a real 0 and decays")
        XCTAssertFalse(r[10].lowConfidence)
        // The flag lasts one acute window (7 days) after the gap.
        days += (11..<18).map { d($0, true, 60) }
        let later = BoutTRIMPLoad.trainingLoad(days: days)
        XCTAssertTrue(later[16].lowConfidence)
        XCTAssertFalse(later[17].lowConfidence)
    }

    /// Ravi/Quinn: a not-worn gap of more than 7 days resets to unprimed (nil) until re-primed.
    func testTenDayGapResetsToUnprimed() {
        var days = (0..<10).map { d($0, true, 60) }
        days += (10..<20).map { d($0, false, nil) }          // 10 days not worn
        days += (20..<27).map { d($0, true, 80) }            // 7 worn days re-prime
        let pts = BoutTRIMPLoad.trainingLoad(days: days)
        XCTAssertEqual(pts[16].acute!, pts[9].acute!, accuracy: 1e-12, "7th gap day: still carried")
        XCTAssertNil(pts[17].acute, "8th consecutive gap day: reset to unprimed")
        XCTAssertNil(pts[25].chronic, "still re-priming")
        XCTAssertEqual(pts[26].acute!, 80, accuracy: 1e-12, "re-primed on the new days only, not the old 60s")
        XCTAssertTrue(pts[25].lowConfidence, "unprimed while re-priming")
        XCTAssertFalse(pts[26].lowConfidence, "re-primed, and 7 days past the last gap day")
    }
}
