import XCTest
@testable import Strand

/// Board UI fixes 1 + 6: ONE ConnectionStatus feeds the Live pill, its Connect callout, the sidebar top
/// line and subline, and the Settings strap card. Exhaustive over every input combination.
final class ConnectionStatusTests: XCTestCase {
    private let amberRed: Set<ConnectionStatus> = [.liveNotPaired, .connected, .pairedIdle, .disconnected]

    func testEverySurfaceAgreesForEveryInputAndBattery() {
        for m in 0..<32 {
            let b = (0..<5).map { m >> $0 & 1 == 1 }
            let st = ConnectionStatus.resolve(activeIsWhoop: b[0], connected: b[1], bonded: b[2],
                                              encryptedBond: b[3], streamingLiveHR: b[4])
            XCTAssertEqual(st.offersConnect, !b[1], "pill offline ⇔ Connect callout ⇔ no link")
            if st == .bondedStreaming || st == .liveNotPaired { XCTAssertTrue(b[0] && b[1] && b[2]) }
            for pct in [nil, 5, 72, 100] as [Int?] {
                let sub = st.subline(batteryPct: pct), det = st.sublineDetail(batteryPct: pct)
                XCTAssertEqual(sub.hasPrefix("Not connected"), st.offersConnect, sub)
                XCTAssertEqual(det.hasPrefix("Not connected"), st.offersConnect, det)
                XCTAssertFalse(sub.contains("in progress") || det.contains("in progress"))
                XCTAssertLessThanOrEqual(sub.count, 32, "sidebar width: \(sub)")
                if amberRed.contains(st) { XCTAssertTrue(sub.contains("Open"), sub) }
                if pct == nil, st == .bondedStreaming || st == .ringStreaming { XCTAssertEqual(sub, "Battery —") }
            }
        }
    }
}
