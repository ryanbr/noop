import Foundation

/// One reading of the process's CPU total: `uptime` is the uptime clock and `cpu` the CPU seconds the process
/// has used since launch, both in seconds.
struct CPUSample: Equatable, Sendable {
    let uptime: Double
    let cpu: Double
}

/// When a backgrounded re-score rests, decided from measured process CPU rather than wall time.
///
/// iOS keeps a per-process CPU ledger and kills a background process that uses more than 48 CPU-s in a
/// 60 s window (80% over 60 s, `cpu_resource_fatal`). The wall-time rule in `RescoreBackgroundPolicy`
/// cannot see CPU the process spent on anything else, such as an offload drain that ended just before the
/// pass resumed, so a pass could start a full work quantum on top of a nearly spent window. This policy reads
/// the window from samples instead and keeps it at or under `budgetSeconds`. The 18 s between that budget and
/// the kernel's 48 s covers what is not known about how `getrusage` and the kernel ledger differ.
///
/// CPU that was never sampled counts as inside the window. A process relaunched for Bluetooth defers every
/// pass while its first drain runs, so it can reach a pass with no samples older than the drain's end. Reading
/// the window from the oldest sample would miss the whole drain. So `windowCPU` is an upper bound whenever no
/// sample sits near the window's start: CPU since launch, or all CPU since a stale anchor. Any unsampled
/// stretch, such as a drain outside a pass, therefore costs one rest at the next pace point, which is the
/// intended protection, and needs no heartbeat timer.
enum CPUPacingPolicy {

    /// The kernel ledger's window.
    static let windowSeconds = 60.0
    /// The most CPU the policy lets the window hold before resting, well under the kernel's 48 s.
    static let budgetSeconds = 30.0
    /// Once resting, rest until the window is this far under the trigger, so a pass does not rest after
    /// every unit once it reaches the budget.
    static let hysteresisSeconds = 10.0
    /// The shortest rest taken. A shorter one is not worth the suspension risk it carries.
    static let minRestSeconds = 5.0
    /// The longest single rest; a pace point re-evaluates after each one.
    static let maxRestSeconds = 60.0
    /// The cap on headroom, the largest CPU gap seen between two pace points in the current pass.
    static let maxHeadroomSeconds = 15.0
    /// A CPU gap between two consecutive pace points above this is logged.
    static let gapLogThresholdSeconds = 10.0
    /// How long samples are kept, apart from the one that anchors the window.
    static let sampleRetentionSeconds = 180.0
    /// The most rests one pace point takes before letting the next unit run.
    static let maxRestsPerPacePoint = 3

    /// The CPU the process used in the window ending at `now`: `now.cpu` minus the latest sample at or before
    /// the window's start, or `now.cpu` itself (CPU since launch) when there is none. Capped at
    /// `windowSeconds`, floored at 0. Nil when any value is non-finite or the samples followed by `now` go
    /// backwards in either field.
    static func windowCPU(_ samples: [CPUSample], now: CPUSample) -> Double? {
        let all = samples + [now]
        guard all.allSatisfy({ $0.uptime.isFinite && $0.cpu.isFinite }),
              zip(all, all.dropFirst()).allSatisfy({ $1.uptime >= $0.uptime && $1.cpu >= $0.cpu })
        else { return nil }
        let start = now.uptime - windowSeconds
        let used = now.cpu - (samples.last(where: { $0.uptime <= start })?.cpu ?? 0)
        return min(max(used, 0), windowSeconds)
    }

    /// Seconds to rest before the next unit of work. Zero while the window holds at most the budget less
    /// `headroom` (capped at `maxHeadroomSeconds`, so the next unit fits). Otherwise long enough for the
    /// window to drop to `hysteresisSeconds` further under that, assuming no CPU while resting, clamped to
    /// `minRestSeconds ... maxRestSeconds`. Nil when `windowCPU` is nil, so the caller can fall back.
    static func restSeconds(_ samples: [CPUSample], now: CPUSample, headroom: Double) -> Double? {
        guard let window = windowCPU(samples, now: now) else { return nil }
        let h = headroom.isNaN ? maxHeadroomSeconds : min(max(headroom, 0), maxHeadroomSeconds)
        guard window > budgetSeconds - h else { return 0 }
        let target = max(0, budgetSeconds - hysteresisSeconds - h)
        // `now` itself always qualifies, since `target` is not negative.
        let oldest = (samples + [now]).first(where: { $0.cpu >= now.cpu - target }) ?? now
        return min(max(oldest.uptime + windowSeconds - now.uptime, minRestSeconds), maxRestSeconds)
    }

    /// `samples` without those older than `sampleRetentionSeconds`, except the newest one at or before the
    /// window's start, which anchors `windowCPU` and must survive pruning.
    static func pruned(_ samples: [CPUSample], now: Double) -> [CPUSample] {
        let anchor = samples.lastIndex(where: { $0.uptime <= now - windowSeconds })
        return samples.indices
            .filter { samples[$0].uptime >= now - sampleRetentionSeconds || $0 == anchor }
            .map { samples[$0] }
    }
}
