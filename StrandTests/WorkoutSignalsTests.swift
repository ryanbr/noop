import Foundation
import XCTest
@testable import Strand

final class WorkoutSignalsTests: XCTestCase {
    func testSessionSurvivesNavigationAndUnmatchedDismiss() {
        var stream = WorkoutStreamDemand()
        XCTAssertEqual(stream.update(workout: true), .start)
        XCTAssertEqual(stream.update(screenDelta: 1), .unchanged)
        XCTAssertEqual(stream.update(screenDelta: -1), .unchanged)
        XCTAssertEqual(stream.update(screenDelta: -1), .unchanged)
        XCTAssertTrue(stream.needed)
        XCTAssertEqual(stream.update(workout: false), .stop)
        XCTAssertEqual(stream.update(workout: false), .unchanged)
    }

    func testEndKeepsIndependentScreenAlive() {
        var stream = WorkoutStreamDemand()
        XCTAssertEqual(stream.update(screenDelta: 1), .start)
        XCTAssertEqual(stream.update(workout: true), .unchanged)
        XCTAssertEqual(stream.update(workout: false), .unchanged)
        XCTAssertEqual(stream.update(screenDelta: -1), .stop)
    }

    func testOnlyFreshWorkoutHeartRateIsShown() {
        let now = Date(timeIntervalSince1970: 100)
        XCTAssertNil(WorkoutSignals.heartRate(120, sample: nil, now: now))
        XCTAssertNil(WorkoutSignals.heartRate(nil, sample: 100, now: now))
        XCTAssertNil(WorkoutSignals.heartRate(120, sample: 87, now: now))
        XCTAssertNil(WorkoutSignals.heartRate(120, sample: 101, now: now))
        XCTAssertEqual(WorkoutSignals.heartRate(120, sample: 88, now: now), 120)
    }

    func testLocationMustBelongToCurrentLeg() {
        XCTAssertFalse(WorkoutSignals.acceptsTime(99, since: 100, previous: nil, now: 101))
        XCTAssertFalse(WorkoutSignals.acceptsTime(101, since: 100, previous: 101, now: 102))
        XCTAssertFalse(WorkoutSignals.acceptsTime(101, since: 100, previous: 102, now: 103))
        XCTAssertFalse(WorkoutSignals.acceptsTime(103, since: 100, previous: 100, now: 102))
        XCTAssertTrue(WorkoutSignals.acceptsTime(101, since: 101, previous: 99, now: 101))
    }

    func testSpeedRespectsUnitsValidityAndExpiry() {
        let now = Date(timeIntervalSince1970: 20)
        func speed(_ value: Double?, at ms: Int64? = 20_000) -> Double? {
            WorkoutSignals.speedKmh(metresPerSecond: value, timestamp: ms, now: now)
        }
        XCTAssertEqual(speed(5), 18)
        XCTAssertEqual(speed(0), 0)
        XCTAssertNil(speed(nil))
        XCTAssertNil(speed(-1))
        XCTAssertNil(speed(.nan))
        XCTAssertNil(speed(5, at: nil))
        XCTAssertNil(speed(5, at: 7_000))
    }

    func testPreviewPreservesStartAndEndWithoutChangingSource() {
        let points = Array(0...10_000)
        let preview = WorkoutSignals.preview(points)
        XCTAssertEqual(preview.count, 512)
        XCTAssertEqual(preview.first, 0)
        XCTAssertEqual(preview.last, 10_000)
        XCTAssertEqual(points.count, 10_001)
        XCTAssertEqual(WorkoutSignals.preview([1, 2, 3], limit: 1), [1, 3])
        XCTAssertEqual(WorkoutSignals.preview([Int]()), [])
    }
}
