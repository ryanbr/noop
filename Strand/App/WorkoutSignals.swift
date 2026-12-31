import Foundation

/// The workout and the visible HR screens have separate lifetimes. Closing a screen
/// (even one which never acquired a reference) cannot release the workout.
struct WorkoutStreamDemand {
    enum Edge: Equatable { case start, stop, unchanged }
    private var screens = 0
    private var recording = false
    var needed: Bool { recording || screens > 0 }

    mutating func update(workout: Bool? = nil, screenDelta: Int = 0) -> Edge {
        let wasNeeded = needed
        if let workout { recording = workout }
        screens = max(0, screens + screenDelta)
        guard needed != wasNeeded else { return .unchanged }
        return needed ? .start : .stop
    }
}

enum WorkoutSignals {
    /// Only a new sample from this workout can light up the live value. A passive
    /// cached rate may outlive its connection, or be left over from a previous run.
    static func heartRate(_ bpm: Int?, sample: Int?, now: Date) -> Int? {
        guard let sample else { return nil }
        let age = now.timeIntervalSince1970 - Double(sample)
        return (0...12).contains(age) ? bpm : nil
    }

    /// Reject cached locations from before Start/Resume and duplicates from
    /// batched Core Location deliveries, before they can move the speed filter.
    static func acceptsTime(_ time: Int64, since: Int64, previous: Int64?, now: Int64) -> Bool {
        guard time >= since, time <= now else { return false }
        return previous.map { time > $0 } ?? true
    }

    static func speedKmh(metresPerSecond: Double?, timestamp: Int64?, now: Date) -> Double? {
        guard let speed = metresPerSecond, speed.isFinite, speed >= 0, let timestamp else { return nil }
        let age = now.timeIntervalSince1970 - Double(timestamp) / 1000
        guard (0...12).contains(age) else { return nil }
        return speed * 3.6
    }

    /// Display only. Keep both ends and bound MapKit work on long outings.
    static func preview<T>(_ points: [T], limit: Int = 512) -> [T] {
        let count = max(2, limit)
        guard points.count > count else { return points }
        return (0..<count).map { points[$0 * (points.count - 1) / (count - 1)] }
    }
}
