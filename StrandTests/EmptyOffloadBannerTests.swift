import XCTest
@testable import Strand

/// #1754: the empty-offload banner reflects the ACTUAL state and never blames the clock when this
/// connect's GET_CLOCK answered with a set clock.
final class EmptyOffloadBannerTests: XCTestCase {
    private let now = 1_797_237_000
    private func banner(_ clock: Bool, _ noCursor: Bool, _ stale: Int?) -> String {
        Backfiller.emptyOffloadBanner(clockCorrelated: clock, noFlashCursor: noCursor,
                                      staleNewest: stale, wallNowUnix: now)
    }

    func testClockIsNeverBlamedWhenCorrelated() {
        for noCursor in [false, true] {
            for stale in [nil, now - 10 * 86_400] as [Int?] {
                let b = banner(true, noCursor, stale)
                XCTAssertFalse(b.contains("lost sync"), b)
                XCTAssertFalse(b.contains("re-sets its clock"), b)
                if noCursor || stale != nil { XCTAssertTrue(b.contains("Clock is fine (checked just now)"), b) }
            }
        }
    }

    func testEachStateNamesANextAction() {
        for clock in [false, true] { for noCursor in [false, true] { for stale in [nil, now - 5 * 86_400] as [Int?] {
            let b = banner(clock, noCursor, stale)
            XCTAssertTrue(["charge", "share a strap log", "sync again", "restart strap"].contains { b.lowercased().contains($0) }, b)
        } } }
    }

    func testUncorrelatedKeepsTheClockAdvice() {
        XCTAssertEqual(banner(false, true, nil), Backfiller.noFlashCursorBanner)
        XCTAssertEqual(banner(false, false, now - 3 * 86_400),
                       Backfiller.staleRecordBanner(newestUnix: now - 3 * 86_400, wallNowUnix: now))
        XCTAssertEqual(banner(false, false, nil), Backfiller.noSensorRecordsBanner)
        XCTAssertEqual(banner(true, false, nil), Backfiller.noSensorRecordsBanner, "advancing cursor: sensor, not clock")
        XCTAssertTrue(banner(true, false, now - 10 * 86_400).contains("10 day(s) old"))
    }

    func testOnlyAPlausibleReplyCountsAsClockSet() {
        XCTAssertTrue(Backfiller.clockReplyIsSet(deviceUnix: now, hostUnix: now))
        XCTAssertTrue(Backfiller.clockReplyIsSet(deviceUnix: now - 86_400, hostUnix: now))
        XCTAssertFalse(Backfiller.clockReplyIsSet(deviceUnix: 31_553_056, hostUnix: now), "1971 RTC is not set")
    }
}
