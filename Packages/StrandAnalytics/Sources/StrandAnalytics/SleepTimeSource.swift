import Foundation

/// Where a ring night that arrived without sleep stages takes its start and end from.
public enum SleepTimeSource: String, CaseIterable, Sendable {
    /// The bed window the ring measured (0x76).
    case ring
    /// The span NOOP finds in heart rate.
    case noop

    public static let storageKey = "noop.sleepTimeSource"
    /// Kotlin twin: `SleepTimeSource.fromPersisted`.
    public static func persisted(_ value: String?) -> SleepTimeSource {
        value.flatMap(Self.init(rawValue:)) ?? .ring
    }
}
