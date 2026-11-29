import XCTest
@testable import Strand

/// The launch line (`launch: cause=... silentFor=...`) names a cause only from three observed facts, in a
/// fixed precedence, and says `unknown` rather than guessing when none was seen.
final class LaunchCauseTests: XCTestCase {

    func testRestorationOutranksEverything() {
        XCTAssertEqual(LaunchCause.resolve(restored: true, backgroundTask: true, sceneActive: true), .restoration)
        XCTAssertEqual(LaunchCause.resolve(restored: true, backgroundTask: false, sceneActive: false), .restoration)
    }

    func testBackgroundTaskOutranksUser() {
        XCTAssertEqual(LaunchCause.resolve(restored: false, backgroundTask: true, sceneActive: true), .backgroundTask)
        XCTAssertEqual(LaunchCause.resolve(restored: false, backgroundTask: true, sceneActive: false), .backgroundTask)
    }

    func testUserWhenOnlyTheSceneBecameActive() {
        XCTAssertEqual(LaunchCause.resolve(restored: false, backgroundTask: false, sceneActive: true), .user)
    }

    func testNoFactIsUnknown() {
        XCTAssertEqual(LaunchCause.resolve(restored: false, backgroundTask: false, sceneActive: false), .unknown)
    }

    func testRawValuesAreTheLoggedWords() {
        XCTAssertEqual(LaunchCause.backgroundTask.rawValue, "background-task")
        XCTAssertEqual(LaunchCause.restoration.rawValue, "restoration")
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
        XCTAssertEqual(LaunchCause.line(cause: .backgroundTask, silence: 3 * 3600 + 22 * 60),
                       "launch: cause=background-task silentFor=3h 22m since the previous run's last line")
        XCTAssertEqual(LaunchCause.line(cause: .unknown, silence: nil),
                       "launch: cause=unknown silentFor=unknown")
        XCTAssertEqual(LaunchCause.line(cause: .user, silence: -5),
                       "launch: cause=user silentFor=unknown")
    }

    /// One line per launch, from whichever of restoration or the timer settles first, and never a second.
    func testSignalsEmitExactlyOnceAndRestorationSettlesEarly() {
        let signals = LaunchSignals()
        let lines = LockedLines()
        signals.noteBackgroundTask()
        signals.noteSceneActive()
        signals.arm(silence: 60, after: 0.2) { lines.add($0) }
        signals.noteRestored()
        XCTAssertEqual(lines.all, ["launch: cause=restoration silentFor=0h 1m since the previous run's last line"])
        let settled = expectation(description: "timer fires after settle")
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.5) { settled.fulfill() }
        wait(for: [settled], timeout: 2)
        XCTAssertEqual(lines.all.count, 1)
    }

    func testTimerEmitsWhenNoRestorationArrives() {
        let signals = LaunchSignals()
        let lines = LockedLines()
        let emitted = expectation(description: "emitted")
        signals.noteBackgroundTask()
        signals.arm(silence: nil, after: 0.05) { lines.add($0); emitted.fulfill() }
        wait(for: [emitted], timeout: 2)
        XCTAssertEqual(lines.all, ["launch: cause=background-task silentFor=unknown"])
    }
}

private final class LockedLines: @unchecked Sendable {
    private let lock = NSLock()
    private var lines: [String] = []
    func add(_ line: String) { lock.lock(); lines.append(line); lock.unlock() }
    var all: [String] { lock.lock(); defer { lock.unlock() }; return lines }
}
