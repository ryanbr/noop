import XCTest
import WhoopProtocol
@testable import Strand

/// A WHOOP 4.0 that answered SEND_HISTORICAL_DATA with PENDING and then served no history, while its own
/// event / console traffic kept re-arming the idle timeout: the session never ended and "Syncing" spun
/// for as long as the app stayed alive.
final class BLEManagerBackfillProgressTests: XCTestCase {

    private func w4(_ type: UInt8) -> [UInt8] { var f = [UInt8](repeating: 0, count: 8); f[4] = type; return f }
    private func w5(_ type: UInt8) -> [UInt8] { var f = [UInt8](repeating: 0, count: 12); f[8] = type; return f }

    /// THE REGRESSION TEST: EVENT / CONSOLE before any history must not keep the session open.
    func testEventAndConsoleBeforeHistoryAreNotProgress() {
        XCTAssertFalse(BLEManager.offloadFrameIsProgress(w4(48), family: .whoop4, historyStarted: false))
        XCTAssertFalse(BLEManager.offloadFrameIsProgress(w4(50), family: .whoop4, historyStarted: false))
    }

    func testEventAndConsoleAfterHistoryStartedAreProgress() {
        XCTAssertTrue(BLEManager.offloadFrameIsProgress(w4(48), family: .whoop4, historyStarted: true))
        XCTAssertTrue(BLEManager.offloadFrameIsProgress(w4(50), family: .whoop4, historyStarted: true))
    }

    func testHistoryAndMetadataAlwaysProgress() {
        for t: UInt8 in [47, 49, 56] {
            XCTAssertTrue(BLEManager.offloadFrameIsProgress(w4(t), family: .whoop4, historyStarted: false))
            XCTAssertTrue(BLEManager.offloadFrameIsProgress(w5(t), family: .whoop5, historyStarted: false))
        }
    }

    func testLiveFloodAndShortFramesNeverProgress() {
        XCTAssertFalse(BLEManager.offloadFrameIsProgress(w4(43), family: .whoop4, historyStarted: true))
        XCTAssertFalse(BLEManager.offloadFrameIsProgress([0, 0, 0], family: .whoop4, historyStarted: true))
        // 5/MG reads byte 8, not byte 4.
        XCTAssertFalse(BLEManager.offloadFrameIsProgress(w4(47), family: .whoop5, historyStarted: false))
    }

    func testBackstopEndsOnlyAStalledOpenSession() {
        let cap = TimeInterval(BLEManager.backfillStallBackstopSeconds)
        XCTAssertFalse(BLEManager.backfillSessionStalled(backfilling: true, secondsSinceProgress: 60))
        XCTAssertFalse(BLEManager.backfillSessionStalled(backfilling: true, secondsSinceProgress: cap))
        XCTAssertTrue(BLEManager.backfillSessionStalled(backfilling: true, secondsSinceProgress: cap + 1))
        XCTAssertFalse(BLEManager.backfillSessionStalled(backfilling: false, secondsSinceProgress: 3_600))
    }
}
