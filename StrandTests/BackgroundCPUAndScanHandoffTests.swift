import XCTest
import StrandAnalytics
@testable import Strand

/// The two fixes for an iPhone left in the background during a WHOOP 5.0 history drain: the clock
/// readout no longer scans the whole log per render, and a scan still running when the app leaves the
/// screen hands off to a targeted connect.
@MainActor
final class BackgroundCPUAndScanHandoffTests: XCTestCase {

    // MARK: LiveState.clockCorrelatedDevice

    func testClockReadoutIsNilWithoutACorrelationLine() {
        let live = LiveState()
        live.append(log: "WHOOP 5/MG: CLIENT_HELLO acked — link established")
        XCTAssertNil(live.clockCorrelatedDevice)
        XCTAssertNil(ConnectionReadout.clockCorrelatedDevice(logLines: live.log))
    }

    // Same answer as the scan it replaces: the newest correlation line wins, tagged or not.
    func testClockReadoutMatchesTheLogScanAndTracksTheNewestLine() {
        let live = LiveState()
        live.append(log: "Clock correlated: device=100 wall=1782475200")
        live.append(log: "HR notify: 70 bpm, rr=0")
        live.append(log: "Clock correlated: device=1782475600 wall=1782475601 (after retry 1)", domain: .connection)
        live.append(log: "Backfill: session started — historical offload requested")
        XCTAssertEqual(live.clockCorrelatedDevice, 1_782_475_600)
        XCTAssertEqual(live.clockCorrelatedDevice, ConnectionReadout.clockCorrelatedDevice(logLines: live.log))
    }

    // A newest marker line with no parseable device field reads nil, as the scan does: it never falls
    // back to an older line.
    func testClockReadoutFollowsTheScanWhenTheNewestLineHasNoValue() {
        let live = LiveState()
        live.append(log: "Clock correlated: device=1782475600 wall=1782475601")
        live.append(log: "Clock correlated: (no device field)")
        XCTAssertNil(live.clockCorrelatedDevice)
        XCTAssertNil(ConnectionReadout.clockCorrelatedDevice(logLines: live.log))
    }

    // Once the ring trim drops the line, the readout drops it too, exactly like scanning `log` would.
    func testClockReadoutForgetsALineTheRingTrimmedAway() {
        let live = LiveState()
        live.append(log: "Clock correlated: device=1782475600 wall=1782475601")
        for i in 0..<(LiveState.maxLogLines + 300) { live.append(log: "filler \(i)") }
        XCTAssertFalse(live.log.contains { $0.contains("Clock correlated:") })
        XCTAssertNil(live.clockCorrelatedDevice)
        XCTAssertNil(ConnectionReadout.clockCorrelatedDevice(logLines: live.log))
    }

    // Still present while the line survives the trim.
    func testClockReadoutKeepsALineTheTrimKept() {
        let live = LiveState()
        for i in 0..<(LiveState.maxLogLines + 300) { live.append(log: "filler \(i)") }
        live.append(log: "Clock correlated: device=1782475600 wall=1782475601")
        for i in 0..<100 { live.append(log: "after \(i)") }
        XCTAssertEqual(live.clockCorrelatedDevice, 1_782_475_600)
        XCTAssertEqual(live.clockCorrelatedDevice, ConnectionReadout.clockCorrelatedDevice(logLines: live.log))
    }

    // MARK: BLEManager.shouldHandOffScanOnBackground

    func testHandsOffAStillRunningScanWhenAStrapIsKnown() {
        XCTAssertTrue(BLEManager.shouldHandOffScanOnBackground(
            isScanning: true, connected: false, intentionalDisconnect: false, hasKnownStrap: true))
    }

    func testKeepsScanningWhenThereIsNoStrapToTarget() {
        XCTAssertFalse(BLEManager.shouldHandOffScanOnBackground(
            isScanning: true, connected: false, intentionalDisconnect: false, hasKnownStrap: false))
    }

    func testDoesNothingWhenNotScanning() {
        XCTAssertFalse(BLEManager.shouldHandOffScanOnBackground(
            isScanning: false, connected: false, intentionalDisconnect: false, hasKnownStrap: true))
    }

    func testDoesNothingWhileConnected() {
        XCTAssertFalse(BLEManager.shouldHandOffScanOnBackground(
            isScanning: true, connected: true, intentionalDisconnect: false, hasKnownStrap: true))
    }

    func testRespectsTheUsersOwnDisconnect() {
        XCTAssertFalse(BLEManager.shouldHandOffScanOnBackground(
            isScanning: true, connected: false, intentionalDisconnect: true, hasKnownStrap: true))
    }
}
