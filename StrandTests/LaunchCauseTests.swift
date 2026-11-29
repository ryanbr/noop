import XCTest
@testable import Strand

/// The launch line (`launch: cause=... restoredState=... silentFor=...`) names a cause only from three observed facts, in a
/// fixed precedence, and says `unknown` rather than guessing when none was seen.
final class LaunchCauseTests: XCTestCase {

    func testBluetoothRelaunchOutranksEverything() {
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: true, backgroundTask: true, sceneActive: true),
                       .bluetoothRelaunch)
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: true, backgroundTask: false, sceneActive: false),
                       .bluetoothRelaunch)
    }

    func testBackgroundTaskOutranksUser() {
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: false, backgroundTask: true, sceneActive: true),
                       .backgroundTask)
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: false, backgroundTask: true, sceneActive: false),
                       .backgroundTask)
    }

    func testUserWhenOnlyTheSceneBecameActive() {
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: false, backgroundTask: false, sceneActive: true), .user)
    }

    func testNoFactIsUnknown() {
        XCTAssertEqual(LaunchCause.resolve(bluetoothRelaunch: false, backgroundTask: false, sceneActive: false),
                       .unknown)
    }

    func testRawValuesAreTheLoggedWords() {
        XCTAssertEqual(LaunchCause.backgroundTask.rawValue, "background-task")
        XCTAssertEqual(LaunchCause.bluetoothRelaunch.rawValue, "bluetooth-relaunch")
    }

    func testSilenceText() {
        XCTAssertEqual(LaunchCause.silenceText(seconds: 0), "0h 0m")
        XCTAssertEqual(LaunchCause.silenceText(seconds: 59), "0h 0m")
        XCTAssertEqual(LaunchCause.silenceText(seconds: 5 * 60 + 30), "0h 5m")
        XCTAssertEqual(LaunchCause.silenceText(seconds: 23 * 3600 + 59 * 60), "23h 59m")
        XCTAssertEqual(LaunchCause.silenceText(seconds: 25 * 3600 + 3 * 60), "25h 3m")
        XCTAssertNil(LaunchCause.silenceText(seconds: -1))
        XCTAssertNil(LaunchCause.silenceText(seconds: .infinity))
    }

    func testLine() {
        XCTAssertEqual(LaunchCause.line(cause: .backgroundTask, restoredState: false, silence: 3 * 3600 + 22 * 60),
                       "launch: cause=background-task restoredState=no silentFor=3h 22m since the previous run's last line")
        XCTAssertEqual(LaunchCause.line(cause: .unknown, restoredState: false, silence: nil),
                       "launch: cause=unknown restoredState=no silentFor=unknown")
        XCTAssertEqual(LaunchCause.line(cause: .user, restoredState: true, silence: -5),
                       "launch: cause=user restoredState=yes silentFor=unknown")
    }

    /// The device case: the person opened the app and iOS still delivered saved central state. Restored
    /// state alone must not name the launch a Bluetooth relaunch.
    func testRestoredStateOnAUserLaunchStaysAUserLaunch() {
        let signals = LaunchSignals()
        let lines = LockedLines()
        let emitted = expectation(description: "emitted")
        signals.arm(silence: 0, after: 0.1) { lines.add($0); emitted.fulfill() }
        signals.noteRestoredState()
        signals.noteSceneActive()
        wait(for: [emitted], timeout: 2)
        XCTAssertEqual(lines.all, ["launch: cause=user restoredState=yes silentFor=0h 0m since the previous run's last line"])
    }

    /// Only the launch options name a Bluetooth relaunch, and the line is written once, after the settle.
    func testBluetoothRelaunchEmitsExactlyOnce() {
        let signals = LaunchSignals()
        let lines = LockedLines()
        let emitted = expectation(description: "emitted")
        signals.noteBluetoothRelaunch()
        signals.arm(silence: 60, after: 0.1) { lines.add($0); emitted.fulfill() }
        signals.noteRestoredState()
        wait(for: [emitted], timeout: 2)
        let after = expectation(description: "nothing more")
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.3) { after.fulfill() }
        wait(for: [after], timeout: 2)
        XCTAssertEqual(lines.all,
                       ["launch: cause=bluetooth-relaunch restoredState=yes silentFor=0h 1m since the previous run's last line"])
    }

    func testTimerEmitsWithNoOtherFact() {
        let signals = LaunchSignals()
        let lines = LockedLines()
        let emitted = expectation(description: "emitted")
        signals.noteBackgroundTask()
        signals.arm(silence: nil, after: 0.05) { lines.add($0); emitted.fulfill() }
        wait(for: [emitted], timeout: 2)
        XCTAssertEqual(lines.all, ["launch: cause=background-task restoredState=no silentFor=unknown"])
    }
}

private final class LockedLines: @unchecked Sendable {
    private let lock = NSLock()
    private var lines: [String] = []
    func add(_ line: String) { lock.lock(); lines.append(line); lock.unlock() }
    var all: [String] { lock.lock(); defer { lock.unlock() }; return lines }
}
