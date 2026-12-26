import XCTest
@testable import StrandAnalytics
import WhoopProtocol

/// Swift twin of `SleepSilentGapBridgeTest`.
///
/// `hrSleepBandAcross` reads `(a, b]`, and `b` is the first sample after the gap. When a strap banks HR
/// and motion together, a total dropout therefore still leaves one beat in the interval, and that single
/// beat vouched for the whole gap. On a real WHOOP 5.0 night the hours after a four-hour dropout were
/// joined to the minutes before it, the run was more than half HR gap, and the off-wrist backstop
/// dropped the night, worn hours included.
final class SleepSilentGapBridgeTests: XCTestCase {

    private let baseline = 60.0
    private let boundS = SleepStager.sparseBridgeGapMin * 60

    private func hr(_ ts: [Int], bpm: Int = 50) -> [HRSample] { ts.map { HRSample(ts: $0, bpm: bpm) } }

    // MARK: - hrSleepBandAcross

    /// The defect itself: the only beat in the interval is the one that ends the gap.
    func testTheBeatThatEndsAGapDoesNotVouchForIt() {
        XCTAssertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600, hr: hr([0, 4 * 3600]), baseline: baseline))
    }

    /// HR that covers only the start of the interval says nothing about the silent rest of it.
    func testASilentTailIsNotVouchedForByTheHead() {
        let head = hr(Array(stride(from: 60, through: 3600, by: 60)))
        XCTAssertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600, hr: head, baseline: baseline))
    }

    /// The bound is inclusive, matching the bridge's own `gap > bridgeGapS`.
    func testTheBoundIsTheBridgesOwn() {
        XCTAssertTrue(SleepStager.hrSleepBandAcross(0, boundS, hr: hr([boundS]), baseline: baseline))
        XCTAssertFalse(SleepStager.hrSleepBandAcross(0, boundS + 1, hr: hr([boundS + 1]), baseline: baseline))
    }

    /// A motion-only dropout is what the bridge exists for: HR keeps reporting, so it still vouches.
    func testHRReportingThroughTheGapStillVouches() {
        let through = hr(Array(stride(from: 600, through: 4 * 3600, by: 600)))
        XCTAssertTrue(SleepStager.hrSleepBandAcross(0, 4 * 3600, hr: through, baseline: baseline))
        XCTAssertFalse(SleepStager.hrSleepBandAcross(0, 4 * 3600, hr: through.map { HRSample(ts: $0.ts, bpm: 90) },
                                                     baseline: baseline))
    }

    // MARK: - end to end through detectSleep

    private let refMidnight = 1_749_513_600            // 2025-06-10 00:00:00 UTC
    private func at(_ min: Int) -> Int { refMidnight + min * 60 }

    private func still(_ from: Int, _ to: Int) -> [GravitySample] {
        stride(from: at(from), to: at(to), by: 60).map { GravitySample(ts: $0, x: 0, y: 0, z: 1.0) }
    }
    private func moving(_ from: Int, _ to: Int) -> [GravitySample] {
        stride(from: at(from), to: at(to), by: 60).enumerated().map { i, t in
            i % 2 == 0 ? GravitySample(ts: t, x: 1.0, y: 0, z: 0) : GravitySample(ts: t, x: 0, y: 1.0, z: 0)
        }
    }
    private func beats(_ from: Int, _ to: Int, _ bpm: Int) -> [HRSample] {
        (at(from) ..< at(to)).map { HRSample(ts: $0, bpm: bpm) }
    }

    /// An active evening, `before` minutes of stillness from 01:00, `gap` minutes with no data of any
    /// kind, then `after` minutes of worn sleep and an active half hour.
    private func night(before: Int, gap: Int, after: Int) -> (hr: [HRSample], grav: [GravitySample], resume: Int) {
        let resume = 60 + before + gap, wake = resume + after
        return (beats(-240, 60, 90) + beats(60, 60 + before, 52) + beats(resume, wake, 52) + beats(wake, wake + 30, 90),
                moving(-240, 60) + still(60, 60 + before) + still(resume, wake) + moving(wake, wake + 30),
                resume)
    }

    /// The field shape: a short still stretch, four hours of nothing, then a worn night.
    func testTheWornHoursAfterADropoutAreKept() {
        let n = night(before: 40, gap: 235, after: 150)
        var lines: [String] = []
        let out = SleepStager.detectSleep(hr: n.hr, gravity: n.grav, traceSink: { lines.append($0) })
        XCTAssertEqual(out.count, 1, "the worn hours must be kept.\n" + lines.joined(separator: "\n"))
        // The still-window straddles the run edge, so allow it to land a few minutes inside the block.
        XCTAssertEqual(Double(out.first?.start ?? 0), Double(at(n.resume)), accuracy: 600)
        XCTAssertFalse(lines.contains { $0.contains("gate=offWrist") },
                       "the off-wrist backstop must not see a run that spans the gap")
    }

    /// The other outcome of the same join: with enough worn time on both sides the run survived, and the
    /// silent hours inside it were scored as sleep. Each side must stand on its own.
    func testNoSessionSpansASilentGapPastTheBound() {
        let n = night(before: 180, gap: 120, after: 180)
        let out = SleepStager.detectSleep(hr: n.hr, gravity: n.grav)
        XCTAssertEqual(out.count, 2)
        for s in out { XCTAssertFalse(s.start < at(240) && s.end > at(n.resume), "a session spans the silent gap") }
    }

    /// A dropout within the bound is still joined, so a night with a short dropout is not split.
    func testADropoutWithinTheBoundIsStillJoined() {
        let n = night(before: 180, gap: 60, after: 180)
        XCTAssertEqual(SleepStager.detectSleep(hr: n.hr, gravity: n.grav).count, 1)
    }
}
