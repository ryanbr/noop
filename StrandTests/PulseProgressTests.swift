import XCTest
@testable import Strand

final class PulseProgressTests: XCTestCase {
    func testMissingAndUnusableScoresDoNotBecomeZero() {
        XCTAssertNil(PulseProgress.fraction(nil))
        XCTAssertNil(PulseProgress.fraction(.nan))
        XCTAssertNil(PulseProgress.fraction(.infinity))
        XCTAssertEqual(PulseProgress.fraction(0), 0)
    }

    func testDialUsesTheStoredPercentageRatherThanTheDisplayedScore() {
        XCTAssertEqual(PulseProgress.fraction(50), 0.5)
        XCTAssertEqual(PulseProgress.fraction(-2), 0)
        XCTAssertEqual(PulseProgress.fraction(108), 1)
    }

    func testPlanUsesSameUnitsAsRings() {
        XCTAssertEqual(PulseProgress.targetLabels(14...18, on21: true), 14...18)
        XCTAssertEqual(PulseProgress.targetLabels(14...18, on21: false), 67...86)
        XCTAssertEqual(PulseProgress.targetLabels(4...10, on21: false), 19...48)
    }
}
