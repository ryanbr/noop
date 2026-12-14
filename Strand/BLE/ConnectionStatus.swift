import Foundation

/// The ONE connection status behind the Live pill, its Connect callout, the sidebar footer (top line and
/// subline) and the Settings strap card, so none of them can disagree (AGENTS "two readouts of one fact").
/// Pure: no SwiftUI, checked standalone.
public enum ConnectionStatus: Equatable {
    case bondedStreaming, liveNotPaired, ringStreaming, connected, pairedIdle, disconnected

    public static func resolve(activeIsWhoop: Bool, connected: Bool, bonded: Bool,
                        encryptedBond: Bool, streamingLiveHR: Bool) -> ConnectionStatus {
        let active = activeIsWhoop && connected && bonded
        if active && encryptedBond { return .bondedStreaming }
        if active { return .liveNotPaired }
        if connected && streamingLiveHR { return .ringStreaming }
        if connected { return .connected }
        if encryptedBond { return .pairedIdle }
        return .disconnected
    }

    /// True when there is no link, so the pill is in an offline state and a Connect affordance belongs.
    public var offersConnect: Bool { self == .pairedIdle || self == .disconnected }

    /// Top-line label. "Bonded" means an encrypted bond, never the #69 live-HR shortcut.
    public var label: String {
        switch self {
        case .bondedStreaming: String(localized: "Bonded · streaming")
        case .liveNotPaired: String(localized: "Live HR (not fully paired)")
        case .ringStreaming: String(localized: "Streaming")
        case .connected: String(localized: "Connected")
        case .pairedIdle: String(localized: "Paired · idle")
        case .disconnected: String(localized: "Disconnected")
        }
    }

    /// Sidebar subline. `batteryPct` is the ACTIVE device's charge (nil = not reported yet). A linked
    /// device with no reading says "Battery —", never "Strap not connected" under a connected top line.
    /// Board UI fix 6: every amber/red state names the next step (a verb-led action, or the automatic
    /// step NOOP is already taking). Green states carry only the battery.
    public func subline(batteryPct: Int?) -> String {
        let battery = batteryPct.map { String(localized: "Battery \($0)%") } ?? String(localized: "Battery —")
        switch self {
        case .disconnected, .pairedIdle: return String(localized: "Not connected · Open Live")
        // No "pairing in progress": nothing on LiveState attributes an active bond attempt, and an
        // unbonded link can sit with none in flight (#1635). State the fact and the action instead.
        case .liveNotPaired, .connected:
            // ≤32 chars at 100% (sidebar width); the full sentence is in sublineDetail.
            return batteryPct.map { String(localized: "\($0)% · Not paired · Open Devices") }
                ?? String(localized: "Not paired · Open Devices")
        case .bondedStreaming, .ringStreaming: return battery
        }
    }

    /// Full-sentence form of `subline` for `.help()` and VoiceOver, where width does not truncate.
    public func sublineDetail(batteryPct: Int?) -> String {
        switch self {
        case .disconnected: return String(localized: "Not connected. Open Live to connect.")
        case .pairedIdle: return String(localized: "Not connected. Bring the strap closer or open Live.")
        case .liveNotPaired, .connected:
            let battery = batteryPct.map { String(localized: "Battery \($0)%") } ?? String(localized: "Battery —")
            return String(localized: "\(battery). Not paired. Open Devices to pair.")
        default: return subline(batteryPct: batteryPct)
        }
    }
}
