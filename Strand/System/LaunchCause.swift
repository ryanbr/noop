import Foundation

/// How a process of NOOP came to start, as far as three observed facts can say.
///
/// `willRestoreState` is NOT one of them: iOS also delivers saved central state to a process the person
/// opened from the Home Screen, so it says the state came back, not that iOS started the process. Only the
/// launch options' `.bluetoothCentrals` key says that. Restored state is logged beside the cause instead.
///
/// A strap log with a long gap and no disconnect line could not say whether iOS had relaunched the app for
/// Bluetooth, woken it for a background task, or the person had opened it. Each fact below is something the
/// process saw happen; nothing here infers a cause from timing, scene order or the absence of a signal, so
/// `unknown` is a real answer.
enum LaunchCause: String {
    case bluetoothRelaunch = "bluetooth-relaunch"
    case backgroundTask = "background-task"
    case user
    case unknown

    /// Precedence in the order the cases are declared: a process iOS relaunched for Bluetooth that is then
    /// opened by the person is still a Bluetooth relaunch, and a background-task process the person later
    /// opens is still a background-task launch. Only the earliest-explaining fact is named.
    static func resolve(bluetoothRelaunch: Bool, backgroundTask: Bool, sceneActive: Bool) -> LaunchCause {
        if bluetoothRelaunch { return .bluetoothRelaunch }
        if backgroundTask { return .backgroundTask }
        if sceneActive { return .user }
        return .unknown
    }

    /// `23h 1m`: whole hours and the remaining whole minutes. Nil for a gap that cannot be real (negative,
    /// from a clock set backwards), so the log says it does not know rather than printing a made-up figure.
    static func silenceText(seconds: TimeInterval) -> String? {
        guard seconds >= 0, seconds.isFinite else { return nil }
        let minutes = Int(seconds / 60)
        return "\(minutes / 60)h \(minutes % 60)m"
    }

    /// The one always-on line per launch. `restoredState` says whether `willRestoreState` arrived before
    /// the line was written; it is a fact of its own, not a cause.
    static func line(cause: LaunchCause, restoredState: Bool, silence: TimeInterval?) -> String {
        let head = "launch: cause=\(cause.rawValue) restoredState=\(restoredState ? "yes" : "no")"
        guard let text = silence.flatMap({ silenceText(seconds: $0) }) else {
            return "\(head) silentFor=unknown"
        }
        return "\(head) silentFor=\(text) since the previous run's last line"
    }
}

/// The facts `LaunchCause` is resolved from, set by the code that sees each one, and the single line they
/// produce. Thread-safe: `willRestoreState` and a BGTask handler run off the main thread.
final class LaunchSignals: @unchecked Sendable {
    static let shared = LaunchSignals()

    /// How long after launch the line is written, so every fact that is going to arrive has.
    static let settleSeconds: TimeInterval = 5

    private let lock = NSLock()
    private var bluetoothRelaunch = false
    private var restoredState = false
    private var backgroundTask = false
    private var sceneActive = false
    private var emitted = false
    private var silence: TimeInterval?
    private var sink: (@Sendable (String) -> Void)?

    /// From the launch options' `.bluetoothCentrals` key only.
    func noteBluetoothRelaunch() { set { $0.bluetoothRelaunch = true } }
    /// From `willRestoreState`, which also fires on a launch the person started.
    func noteRestoredState() { set { $0.restoredState = true } }
    func noteBackgroundTask() { set { $0.backgroundTask = true } }
    func noteSceneActive() { set { $0.sceneActive = true } }

    /// Start the clock: `silence` is the time since the previous run's last line, measured at launch rather
    /// than when the line is written. The line is written `settleSeconds` later, so a `willRestoreState`
    /// that lands after the launch options is still reported.
    func arm(silence: TimeInterval?, after delay: TimeInterval = LaunchSignals.settleSeconds,
             emit: @escaping @Sendable (String) -> Void) {
        lock.lock()
        self.silence = silence
        sink = emit
        lock.unlock()
        DispatchQueue.global().asyncAfter(deadline: .now() + delay) { [self] in emitOnce() }
    }

    private func set(_ change: (LaunchSignals) -> Void) {
        lock.lock(); defer { lock.unlock() }
        change(self)
    }

    private func emitOnce() {
        lock.lock()
        guard !emitted, let sink else { lock.unlock(); return }
        emitted = true
        let cause = LaunchCause.resolve(bluetoothRelaunch: bluetoothRelaunch, backgroundTask: backgroundTask,
                                        sceneActive: sceneActive)
        let line = LaunchCause.line(cause: cause, restoredState: restoredState, silence: silence)
        lock.unlock()
        sink(line)
    }
}
