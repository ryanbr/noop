import Foundation

/// The once-per-drain latch behind `BLEManager.publishDrainEnded` (#1538).
///
/// A drain is a chain of offload sessions. Several places can know the chain is over (a session that
/// declines to re-kick, the auto-continue cap, an abort, a dropped link), and more than one can fire for
/// the same drain, for example an abort followed by the disconnect that tears the link down. The gate
/// turns that into exactly one end per drain, and none at all when no session ran (a disconnect with
/// nothing offloaded is not a drain end). Pure value type so a test can drive it without a strap.
struct DrainEndGate {
    private var sessionRan = false

    /// An offload session began. Arms the gate for the next end.
    mutating func sessionStarted() { sessionRan = true }

    /// Whether a drain end should be published now. True at most once per armed session.
    mutating func takeEnd() -> Bool {
        guard sessionRan else { return false }
        sessionRan = false
        return true
    }
}
