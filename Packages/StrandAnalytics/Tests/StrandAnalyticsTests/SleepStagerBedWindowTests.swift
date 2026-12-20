import XCTest
import WhoopProtocol
@testable import StrandAnalytics

/// The ring's own bed window (0x76) as the bounds of a night that arrived without a hypnogram.
/// Kotlin twin: `SleepStagerBedWindowTest`, same numbers.
final class SleepStagerBedWindowTests: XCTestCase {
    private let day = "2026-01-10"
    private let bed = 1_768_000_020          // on a whole minute
    private var wake: Int { bed + 8 * 3600 }

    /// Awake at 90 for 6 h, then in bed for 8 h: the first 90 min still at 90, then asleep between 52 and 60.
    private func night() -> ([HRSample], [RRInterval]) {
        var hr: [HRSample] = []
        for t in stride(from: bed - 6 * 3600, to: wake, by: 5) {
            let asleep = t >= bed + 90 * 60
            hr.append(HRSample(ts: t, bpm: asleep ? 56 + Int(sin(Double(t - bed) / 900.0) * 4) : 90))
        }
        return (hr, hr.map { RRInterval(ts: $0.ts, rrMs: 60_000 / $0.bpm) })
    }

    private func event(_ ts: Int, _ start: Int, _ end: Int) -> WhoopEvent {
        WhoopEvent(ts: ts, kind: "OURA_BED_WINDOW", payload: ["start_ts": .int(start), "end_ts": .int(end)])
    }

    func testTheLatestStatementOfANightWins() {
        let events = [event(bed + 3600, bed, bed + 3500), event(wake + 60, bed, wake), event(bed + 7200, bed, bed + 7100),
                      event(bed - 40_000, bed - 50_000, bed - 45_000),
                      WhoopEvent(ts: wake + 90, kind: "OURA_HRV", payload: ["start_ts": .int(1), "end_ts": .int(2)])]
        XCTAssertEqual(SleepStager.bedWindows(events: events),
                       [.init(start: bed - 50_000, end: bed - 45_000), .init(start: bed, end: wake)])
    }

    func testChoosingNoopIgnoresTheRingsWindow() {
        let events = [event(wake + 60, bed, wake)]
        XCTAssertEqual(SleepStager.bedWindows(events: events, source: .ring).count, 1)
        XCTAssertTrue(SleepStager.bedWindows(events: events, source: .noop).isEmpty)
        XCTAssertEqual(SleepTimeSource.persisted(nil), .ring, "the ring is the default")
        XCTAssertEqual(SleepTimeSource.persisted("unknown"), .ring)
        XCTAssertEqual(SleepTimeSource.persisted("noop"), .noop)
    }

    func testTheRingsBoundsReplaceTheHeartRateGuess() throws {
        let (hr, rr) = night()
        let guess = SleepStager.sessionsWithoutHypnogram(day: day, windows: [], hr: hr, rr: rr, resp: [])
        XCTAssertFalse(guess.contains { $0.start == bed }, "without the window the bounds come from heart rate")
        let out = SleepStager.sessionsWithoutHypnogram(day: day, windows: [.init(start: bed, end: wake)],
                                                       hr: hr, rr: rr, resp: [])
        XCTAssertEqual(out.count, 1, "the overlapping heart-rate run must not survive as a second night")
        let s = try XCTUnwrap(out.first)
        XCTAssertEqual([s.start, s.end], [bed, wake])
        XCTAssertTrue(s.hrOnly, "the stages are still NOOP's estimate")
        XCTAssertEqual(s.stages.first?.start, bed)
        XCTAssertEqual(s.stages.last?.end, wake)
        XCTAssertTrue(zip(s.stages, s.stages.dropFirst()).allSatisfy { $0.end == $1.start }, "no gap, no overlap")
        XCTAssertEqual(s.stages.first?.stage, "wake", "90 bpm against a night in the fifties is not sleep")
        XCTAssertEqual(s.efficiency, 1 - 90.0 / 480.0, accuracy: 0.01)
    }

    func testAStoredHypnogramAlwaysWins() {
        let (hr, rr) = night()
        let stored = SleepSession(start: bed + 600, end: wake - 600, efficiency: 0.9,
                                  stages: [StageSegment(start: bed + 600, end: wake - 600, stage: "light")],
                                  restingHR: nil, avgHRV: nil)
        XCTAssertTrue(SleepStager.bedWindowSessions(day: day, windows: [.init(start: bed, end: wake)],
                                                    known: [stored], hr: hr, rr: rr, resp: []).isEmpty)
    }

    /// The lookback covers two evenings: last night's hypnogram must not hide tonight's missing one.
    func testAnEarlierNightsHypnogramDoesNotBlockThisNight() {
        let (hr, rr) = night()
        let earlier = SleepSession(start: bed - 90_000, end: bed - 60_000, efficiency: 0.9, stages: [],
                                   restingHR: nil, avgHRV: nil)
        XCTAssertEqual(SleepStager.bedWindowSessions(day: day, windows: [.init(start: bed, end: wake)],
                                                     known: [earlier], hr: hr, rr: rr, resp: []).count, 1)
    }

    func testAWindowWithoutEnoughHeartRateOrTimeIsNotStaged() {
        let (hr, rr) = night()
        let partial = hr.filter { $0.ts < bed + 2 * 3600 }
        var lines: [String] = []
        XCTAssertTrue(SleepStager.bedWindowSessions(day: day, windows: [.init(start: bed, end: wake)],
                                                    hr: partial, rr: rr, resp: [], traceSink: { lines.append($0) }).isEmpty)
        XCTAssertEqual(lines, ["[sleep] ring bed window day=2026-01-10 minutes=480 hrCoveragePct=25 kept=false"])
        XCTAssertTrue(SleepStager.bedWindowSessions(day: day, windows: [.init(start: bed, end: bed + 1800)],
                                                    hr: hr, rr: rr, resp: []).isEmpty)
    }

    func testRaisedHeartRateMustLastTwentyMinutes() {
        func samples(raisedMinutes: Int) -> [HRSample] {
            (0..<300).map { HRSample(ts: bed + $0 * 60, bpm: (100..<100 + raisedMinutes).contains($0) ? 80 : 55) }
        }
        XCTAssertTrue(SleepStager.raisedHrSpans(samples(raisedMinutes: 19)).isEmpty)
        let spans = SleepStager.raisedHrSpans(samples(raisedMinutes: 20))
        XCTAssertEqual(spans.map { [$0.start, $0.end] }, [[bed + 100 * 60, bed + 120 * 60]])
        XCTAssertTrue(SleepStager.raisedHrSpans([]).isEmpty)
    }

    func testOverlayWakeSplitsAndMergesWithoutMovingTheBounds() {
        let stages = [StageSegment(start: 0, end: 100, stage: "light"), StageSegment(start: 100, end: 200, stage: "deep"),
                      StageSegment(start: 200, end: 300, stage: "wake")]
        XCTAssertEqual(SleepStager.overlayWake(stages, spans: [(start: 50, end: 120), (start: 180, end: 210)]),
                       [StageSegment(start: 0, end: 50, stage: "light"), StageSegment(start: 50, end: 120, stage: "wake"),
                        StageSegment(start: 120, end: 180, stage: "deep"), StageSegment(start: 180, end: 300, stage: "wake")])
        XCTAssertEqual(SleepStager.overlayWake(stages, spans: []), stages)
    }
}
