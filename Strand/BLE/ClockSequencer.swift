import Foundation

/// #2869: the WHOOP 4.0 clock exchange as a pure state machine, so its ordering is unit-tested rather
/// than trusted. Hardware showed the strap answers one command at a time: a GET_CLOCK sent straight
/// behind the SET_CLOCKs was never answered, while a GET sent after the SET reply (or ~1 s) always was.
///
/// Rules:
/// - GET_CLOCK is never sent before the SET_CLOCK reply or `setWait` seconds, whichever is first.
/// - A strap remembered as legacy-only gets the 9-byte SET alone; if that draws no reply within
///   `setWait`, the sequencer falls back ONCE to both forms (firmware may have changed under us).
/// BLEManager drives it: `start` / `setAcked` / `tick` return the writes to perform.
struct ClockSequencer: Equatable {
    enum Action: Equatable {
        /// Send SET_CLOCK: the 9-byte form only when `legacyOnly`, else both forms.
        case sendSet(legacyOnly: Bool)
        case sendGet(payload: [UInt8])
    }

    static let setWait: TimeInterval = 1
    /// How long a sent GET_CLOCK owns the link: no offload and no retry until its reply or this much time.
    static let getWait: TimeInterval = 3

    private(set) var awaitingSince: TimeInterval?
    private var legacyOnly = false
    private var fellBack = false
    private var getPayload: [UInt8]?
    /// When the last GET_CLOCK went out with no reply yet.
    private(set) var getSentAt: TimeInterval?

    /// Begin one exchange. `getPayload` nil means SET only (no correlation wanted).
    mutating func start(legacyOnly: Bool, getPayload: [UInt8]?, now: TimeInterval) -> [Action] {
        self.legacyOnly = legacyOnly; fellBack = false; self.getPayload = getPayload; awaitingSince = now
        return [.sendSet(legacyOnly: legacyOnly)]
    }

    /// The strap answered SET_CLOCK: release the GET now.
    mutating func setAcked(now: TimeInterval) -> [Action] {
        guard awaitingSince != nil else { return [] }
        return finish(now: now)
    }

    /// The strap answered GET_CLOCK: the exchange is over.
    mutating func getReplied() { getSentAt = nil }

    /// #2869 hardware: a history offload started on top of an unanswered GET_CLOCK and the reply was lost.
    /// Busy while waiting on the SET reply, or within `getWait` of an unanswered GET.
    func busy(now: TimeInterval) -> Bool {
        if awaitingSince != nil { return true }
        if let sent = getSentAt, now - sent < Self.getWait { return true }
        return false
    }

    /// A retry may only start a NEW exchange once this one is idle (never on top of a pending GET).
    func mayRetry(now: TimeInterval) -> Bool { !busy(now: now) }

    /// Timer tick: after `setWait` with no reply, fall back once (legacy-only) or release the GET.
    mutating func tick(now: TimeInterval) -> [Action] {
        guard let since = awaitingSince, now - since >= Self.setWait else { return [] }
        if legacyOnly && !fellBack {
            fellBack = true; legacyOnly = false; awaitingSince = now
            return [.sendSet(legacyOnly: false)]
        }
        return finish(now: now)
    }

    mutating func reset() { self = ClockSequencer() }

    private mutating func finish(now: TimeInterval) -> [Action] {
        awaitingSince = nil
        guard let p = getPayload else { return [] }
        getSentAt = now
        return [.sendGet(payload: p)]
    }
}

/// #2869: per-strap memory that SET_CLOCK latches only in the 9-byte form, keyed to the firmware it was
/// learned on. A firmware change invalidates it (newer firmware acks the 9-byte form WITHOUT latching).
enum ClockFormMemory {
    /// Use the 9-byte form alone only when the memory was recorded on the firmware running now.
    static func legacyOnly(storedFirmware: String?, currentFirmware: String?) -> Bool {
        guard let stored = storedFirmware, let current = currentFirmware else { return false }
        return stored == current
    }

    /// True when a stored memory must be cleared: it was learned on a different, known firmware.
    static func shouldClear(storedFirmware: String?, currentFirmware: String?) -> Bool {
        guard let stored = storedFirmware, let current = currentFirmware else { return false }
        return stored != current
    }

    /// Record only when the 9-byte form was acked and the 8-byte form drew no reply on this connect.
    static func shouldRecord(legacyAcked: Bool, shortFormAcked: Bool) -> Bool {
        legacyAcked && !shortFormAcked
    }
}
