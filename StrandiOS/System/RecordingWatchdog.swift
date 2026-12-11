#if os(iOS)
import Combine
import Foundation
import UIKit
import UserNotifications

/// Warns when live heart rate stops reaching NOOP. A WHOOP 5/MG keeps no on-strap history to catch
/// up from, so a swiped-away app, a dropped link or a strap left out of range silently loses that time.
///
/// Two layers: a notification the moment iOS reports the app is terminating, and a dead-man timer that
/// every heart-rate sample pushes [silenceAfter] into the future, so it fires only once samples stop
/// (system kill, crash, Bluetooth drop, strap off). Both share one identifier, so they never stack.
@MainActor
final class RecordingWatchdog {
    static let shared = RecordingWatchdog()

    static let silenceAfter: TimeInterval = 30 * 60
    nonisolated private static let identifier = "netto-recording-watchdog"

    private var cancellables = Set<AnyCancellable>()
    private var lastArmed = Date.distantPast

    private init() {}

    func attach(to live: LiveState) {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
        live.$heartRate
            .compactMap { $0 }
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in MainActor.assumeIsolated { self?.rearm() } }
            .store(in: &cancellables)
        NotificationCenter.default.publisher(for: UIApplication.willTerminateNotification)
            .sink { _ in
                Self.schedule(after: 1, body: String(localized: "NOOP was closed, so heart rate is no longer being recorded. Open NOOP to resume."))
            }
            .store(in: &cancellables)
    }

    private func rearm() {
        let now = Date()
        // Samples arrive about once a second; re-registering the request once a minute is plenty.
        guard now.timeIntervalSince(lastArmed) >= 60 else { return }
        lastArmed = now
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.identifier])
        Self.schedule(after: Self.silenceAfter,
                      body: String(localized: "No heart rate for 30 minutes, so nothing is being recorded. Check the strap and open NOOP."))
    }

    private nonisolated static func schedule(after seconds: TimeInterval, body: String) {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "NOOP is not recording")
        content.body = body
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
        UNUserNotificationCenter.current()
            .add(UNNotificationRequest(identifier: identifier, content: content, trigger: trigger))
    }
}
#endif
