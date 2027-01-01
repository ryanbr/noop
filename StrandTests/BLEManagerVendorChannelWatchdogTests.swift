import XCTest
import WhoopProtocol
@testable import Strand

/// A bonded WHOOP 4.0 whose vendor channel went silent while standard HR kept streaming. The ordinary
/// liveness bounce keys on any notification, so it never fired and history stayed unanswered for hours.
final class BLEManagerVendorChannelWatchdogTests: XCTestCase {

    private func stalled(family: DeviceFamily = .whoop4, bonded: Bool = true, backfilling: Bool = false,
                         silent: TimeInterval, sinceBounce: TimeInterval? = nil) -> Bool {
        BLEManager.whoop4VendorChannelStalled(family: family, bonded: bonded, backfilling: backfilling,
                                              vendorSilentSeconds: silent,
                                              secondsSinceLastStallBounce: sinceBounce)
    }

    /// THE REGRESSION TEST: the field log's shape — over an hour of vendor silence, HR still flowing.
    func testLongVendorSilenceOnBondedWhoop4Bounces() {
        XCTAssertTrue(stalled(silent: 3_960))
    }

    func testSilenceWithinTheFuseDoesNotBounce() {
        XCTAssertFalse(stalled(silent: 60))   // one missed battery poll
        XCTAssertFalse(stalled(silent: BLEManager.whoop4VendorSilenceFuseSeconds))
        XCTAssertTrue(stalled(silent: BLEManager.whoop4VendorSilenceFuseSeconds + 1))
    }

    func testOnlyABondedWhoop4OutsideAnOffloadIsBounced() {
        XCTAssertFalse(stalled(family: .whoop5, silent: 3_600))
        XCTAssertFalse(stalled(bonded: false, silent: 3_600))
        XCTAssertFalse(stalled(backfilling: true, silent: 3_600))
    }

    func testRepeatBouncesAreSpaced() {
        XCTAssertFalse(stalled(silent: 3_600, sinceBounce: 301))
        XCTAssertFalse(stalled(silent: 3_600, sinceBounce: BLEManager.whoop4VendorStallBounceSpacingSeconds - 1))
        XCTAssertTrue(stalled(silent: 3_600, sinceBounce: BLEManager.whoop4VendorStallBounceSpacingSeconds))
    }
}
