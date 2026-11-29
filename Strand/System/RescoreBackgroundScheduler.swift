import Foundation
#if os(iOS)
import BackgroundTasks
import UIKit
#endif

/// Runs a backgrounded re-score somewhere it can actually finish, and records honestly when one did not.
///
/// See `RescoreBackgroundPolicy` for the problem (#1538) and the decision rules. This is the plumbing:
/// the durable "a re-score is owed" mark, the measured duration the policy reads, the iOS
/// execution assertion, and the `BGProcessingTask` that work is escalated to.
///
/// `BGProcessingTask` rather than `BGAppRefreshTask` — the two the app already uses (the scheduled debug
/// export, the Health write-back) are refresh tasks, which are metered for short work. Processing tasks are
/// the long, deferrable kind, which is what an eight-minute pass needs. iOS decides when one runs and
/// favours idle and charging, so this is an "eventually, without needing the user to hold the app open"
/// guarantee, NOT a promise that a score appears moments after a sync. Nothing here claims otherwise, and
/// the honest limit is worth stating: on an install where the pass takes minutes, the score still normally
/// appears when the app is next opened. What changes is that the phone stops paying for a full doomed pass
/// on every single offload to get there.
///
/// HONEST about platform limits, in the shape of `ScheduledDebugExport`:
/// - **macOS** — the app is a normal foreground app with no suspension deadline. Every entry point here is
///   a no-op that reports `.run`, so the existing behaviour is exactly preserved.
/// - **iOS** — needs the `processing` background mode AND the identifier listed in
///   `BGTaskSchedulerPermittedIdentifiers` AND `register()` called before launch finishes. If any of those
///   is missing, `submit` fails gracefully and the foreground path still scores normally.
@MainActor
enum RescoreBackgroundScheduler {

    /// A re-score is OWED: either a pass marked itself started and never marked itself finished (it was
    /// killed), or a trigger deferred one to a background task. Survives process death, which is the
    /// entire point — the process being killed is the event we are trying to observe, and it is not an
    /// event the killed process gets any chance to write down.
    static let owedKey = "noop.rescoreOwed"
    /// Seconds the last COMPLETED pass took. Only ever written by a pass that reached the end.
    static let lastPassSecondsKey = "noop.rescoreLastPassSeconds"

    /// Identifies the MOST RECENT debt, so a pass can tell its own from someone else's (#1681).
    ///
    /// A token rather than a counter, deliberately. A counter needs read-modify-write, and two triggers
    /// marking a debt at the same moment could both read N and both write N+1 — losing an increment, and
    /// with it exactly the debt this is meant to protect. A fresh token is a single write: concurrent
    /// marks each produce a distinct one, the last wins, and it cannot equal any pass's captured token.
    static let owedTokenKey = "noop.rescoreOwedToken"

    /// Whether the outstanding debt was left by a pass that COMPLETED but could not settle, as opposed to
    /// one that was killed partway.
    ///
    /// #2238: the two are not the same question, and `isRescoreOwed` alone cannot tell them apart. A killed
    /// pass deliberately never advanced `analyzeWatermarkKey`, so its resume must force. A pass that
    /// completed and was merely out-voted by a newer token DID advance the watermark on its way out, so its
    /// resume can ask the fingerprint whether anything actually changed and stand down when nothing did.
    ///
    /// Forcing both is what lets an Oura ring draining every 5 minutes re-score 21 nights back to back for
    /// as long as the app is awake: each pass outlives its own debt, the resume forces a fresh one, and the
    /// chain never reaches a quiet interval it can stop at.
    static let owedAfterCompletedPassKey = "noop.rescoreOwedAfterCompletedPass"

    /// Whether a strap offload is draining right now. `AppModel` points it at `live.backfilling`; the default
    /// keeps tests and macOS (which never backgrounds) unaffected. A provider rather than a parameter on
    /// every call so the pace points inside a running pass can read it too.
    static var offloadActive: @MainActor () -> Bool = { false }

    /// Where the hold and resume lines go. Set beside `offloadActive`; the pace points run off the main
    /// actor and have no log handle of their own.
    static var holdLog: @MainActor (String) -> Void = { _ in }

    /// How often a held pass re-checks whether the offload has ended.
    nonisolated static let offloadHoldPollSeconds: Double = 5

    /// How long the drain signal stays up after `offloadActive` falls.
    ///
    /// `live.backfilling` is a per-chunk signal, not a per-drain one: `exitBackfilling` clears it at every
    /// HISTORY_END and `beginBackfill` sets it again after the auto-continue re-kick, with a BLE round trip
    /// between, up to ~24 chunks in one connection. Read raw, each gap would let a cold pass start beside
    /// the drain and would end a hold on a drain that is still going. The gap measured between two sessions
    /// of one drain reached 13 s, so the window sits well above that; `noteDrainEnded` clears it at a real
    /// end, so the longer window never delays work once the drain is over. The UI's own debounce for the
    /// same signal is 3 s (`DebouncedSyncSignal`); this is longer because a wrong "the drain ended" costs a
    /// pass, not a flicker.
    static var offloadGraceSeconds: Double = 30

    /// Uptime (ns) the drain signal was last seen up, or last pushed down by `noteOffloadSignalFell`.
    /// Test-visible so a test can reset it.
    static var lastOffloadSignalAt: UInt64?

    /// Test seam: forces `isBackgrounded`, which is always false on macOS. Nil in production.
    static var isBackgroundedOverride: Bool?

    /// `AppModel` calls this when `offloadActive`'s source falls, so the grace runs from the real end of a
    /// chunk rather than from whenever a poll last happened to see the signal up.
    static func noteOffloadSignalFell(now: UInt64 = DispatchTime.now().uptimeNanoseconds) {
        lastOffloadSignalAt = now
    }

    /// `BLEManager` publishes a drain end where the whole chain of offload sessions is over, so the grace
    /// has nothing left to ride out. Clearing it lets the refresh that follows run, or defer, through
    /// `decide` on its merits instead of being held for up to `offloadGraceSeconds` by a drain that ended.
    /// The raw signal still wins: if it is somehow up, `offloadDraining` re-stamps and reports a drain.
    /// It also records a process-CPU sample, so the drain's CPU is visible to the next pace point.
    static func noteDrainEnded() {
        lastOffloadSignalAt = nil
        recordCPUSample()
    }

    /// Whether a drain is under way: the raw signal, or within `offloadGraceSeconds` of it last being up.
    /// The one reader for the decision and the hold, so the two cannot disagree about whether a drain is on.
    static func offloadDraining(now: UInt64 = DispatchTime.now().uptimeNanoseconds) -> Bool {
        if offloadActive() {
            lastOffloadSignalAt = now
            return true
        }
        guard let last = lastOffloadSignalAt, now >= last else { return false }
        return Double(now - last) / 1_000_000_000 < offloadGraceSeconds
    }

    static var isRescoreOwed: Bool { UserDefaults.standard.bool(forKey: owedKey) }

    /// True only while the outstanding debt came from a completed-but-unsettled pass. Cleared by the next
    /// `markRescoreOwed()`, so a debt recorded by a pass that then dies reverts to forcing.
    static var isOwedAfterCompletedPass: Bool {
        UserDefaults.standard.bool(forKey: owedAfterCompletedPassKey)
    }

    static var currentOwedToken: String? { UserDefaults.standard.string(forKey: owedTokenKey) }

    static var lastCompletedPassSeconds: Double? {
        guard UserDefaults.standard.object(forKey: lastPassSecondsKey) != nil else { return nil }
        let value = UserDefaults.standard.double(forKey: lastPassSecondsKey)
        return value.isFinite && value > 0 ? value : nil
    }

    /// When the last pass started (unix seconds), written only by a pass that is about to work, never by
    /// the deferral path, so repeated deferrals cannot keep a stale debt looking fresh.
    static let lastAttemptStartedAtKey = "noop.rescoreLastAttemptStartedAt"

    /// Seconds since the last pass started, nil if none was ever recorded.
    static var secondsSinceLastAttempt: Double? {
        let started = UserDefaults.standard.double(forKey: lastAttemptStartedAtKey)
        return started > 0 ? Date().timeIntervalSince1970 - started : nil
    }

    /// Mark a re-score as owed. Called by `IntelligenceEngine` once a pass is past every gate and is
    /// definitely about to work — so that a kill leaves the debt behind — and by the deferral path, where
    /// no pass is attempted at all but the work is just as outstanding.
    /// Returns the token stamped on this debt. A pass keeps it and hands it back at completion; every
    /// other caller (the deferral path) can ignore it, since it is not the one that will settle up.
    /// - Parameter passStarting: the caller is a pass about to work (not the deferral path), so the attempt
    ///   time is recorded for `RescoreBackgroundPolicy.interruptedRetryCooldownSeconds`.
    @discardableResult
    static func markRescoreOwed(passStarting: Bool = false) -> String {
        let token = UUID().uuidString
        if passStarting {
            UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: lastAttemptStartedAtKey)
        }
        UserDefaults.standard.set(true, forKey: owedKey)
        UserDefaults.standard.set(token, forKey: owedTokenKey)
        // A fresh debt is unproven until the pass that owns it finishes: if THIS pass is killed, the
        // watermark never advances and its resume must force. Cleared here rather than at completion so
        // the flag describes the CURRENT debt, never the previous one (#2238).
        UserDefaults.standard.set(false, forKey: owedAfterCompletedPassKey)
        return token
    }

    /// May a pass holding [capturedToken] settle the debt?
    ///
    /// Only if nothing newer was recorded while it ran. The bug in #1681 is that this question was never
    /// asked: completion cleared one global boolean unconditionally, so a trigger firing mid-pass — for
    /// data that arrived AFTER the pass had already read its inputs — had its debt erased before the
    /// correction it was recorded for ever ran. The scoring loop starts at today, so the night most
    /// likely to still be syncing is the first thing read and the likeliest to be caught mid-write.
    ///
    /// A pass with NO token never settles. That errs toward one extra pass, which costs battery; the
    /// other direction costs a night's scores until something unrelated happens to re-score it, which is
    /// the failure being fixed.
    ///
    /// Pure, so the rule is pinned without UserDefaults or a background task.
    static func maySettleDebt(capturedToken: String?, currentToken: String?) -> Bool {
        guard let capturedToken, !capturedToken.isEmpty else { return false }
        return capturedToken == currentToken
    }

    /// Settle the debt at the end of a completed pass, beside the watermark advance. A pass that is
    /// killed never reaches this, which is what leaves the mark set for the next launch to find.
    /// [owedToken] is the token this pass received from its own `markRescoreOwed()`. The debt is settled
    /// only if it is still the current one — see `maySettleDebt`. The pass duration is recorded either
    /// way: it is telemetry about THIS pass, and true regardless of whose debt is now outstanding.
    /// Returns whether the debt was actually settled, so the caller can SAY when it was not. Declining
    /// is the interesting outcome and it must not be silent: #1538 cost three nights because the log
    /// recorded that scoring had not happened without ever recording why, and a pass that completes
    /// while leaving the mark set looks identical to one that cleared it unless something says so.
    @discardableResult
    static func markRescoreCompleted(seconds: Double, owedToken: String?) -> Bool {
        let settled = maySettleDebt(capturedToken: owedToken, currentToken: currentOwedToken)
        if settled {
            UserDefaults.standard.set(false, forKey: owedKey)
        } else {
            // #2238: this pass finished and advanced the watermark; only a newer token outvoted it. Record
            // that, so the resume can gate on the fingerprint instead of forcing a pass whose inputs may be
            // byte-identical to the one that just ran.
            UserDefaults.standard.set(true, forKey: owedAfterCompletedPassKey)
        }
        if seconds.isFinite, seconds > 0 {
            UserDefaults.standard.set(seconds, forKey: lastPassSecondsKey)
        }
        return settled
    }

    /// Whether the app is somewhere a long pass might not survive. Always false on macOS — see the type doc.
    ///
    /// Anything that is not `.active` counts, `.inactive` included, which is the conservative direction on
    /// purpose. `.inactive` is the state on the way to suspension, so reading it as "foreground" is the
    /// error that loses work; reading it as "background" costs at most a deferral that the very next
    /// `.active` transition drains. The transient `.inactive` cases — app switcher, notification centre,
    /// an incoming call — therefore self-correct within seconds, and the case that matters is never missed.
    static var isBackgrounded: Bool {
        if let isBackgroundedOverride { return isBackgroundedOverride }
        #if os(iOS)
        return UIApplication.shared.applicationState != .active
        #else
        return false
        #endif
    }

    /// Decide, then either run `work` under an execution assertion or leave it for `BGProcessingTask`.
    ///
    /// `log` goes to the strap log, always — both the decision and its reason. #1538 cost three nights
    /// because the log recorded that scoring had not happened without ever recording why.
    /// `isBackground` defaults to the real application state and is a parameter only so a test can drive
    /// the deferral branch, which is unreachable on macOS (where `isBackgrounded` is always false) and is
    /// exactly where the work-is-owed bookkeeping lives.
    /// - Parameter owesOnDefer: whether a deferral should record a debt for a background task to settle.
    ///   True for a real update path — a completed offload MUST eventually be scored, so deferring it has
    ///   to leave something behind or the work is dropped rather than moved. FALSE for the steady-state
    ///   backstop tick, which by its own contract is not the thing that must happen: every real update
    ///   forces its own pass, so the tick exists only to catch what those missed. Recording a debt for it
    ///   would conjure a forced full pass for a processing task to run when very likely nothing changed,
    ///   which is the churn #1146 exists to avoid. A debt an earlier real pass already recorded is
    ///   untouched either way.
    /// - Parameter passInProgress: a pass is already running in this process; see
    ///   `RescoreBackgroundPolicy.decide`.
    static func run(isBackground: Bool? = nil,
                    owesOnDefer: Bool = true,
                    passInProgress: Bool = false,
                    log: @escaping (String) -> Void,
                    work: () async -> Void) async {
        let decision = RescoreBackgroundPolicy.decide(
            isBackground: isBackground ?? isBackgrounded,
            isRealUpdate: owesOnDefer,
            rescoreAlreadyOwed: isRescoreOwed,
            passInProgress: passInProgress,
            secondsSinceLastAttempt: secondsSinceLastAttempt,
            offloadActive: offloadDraining())

        switch decision {
        case .deferToBackgroundTask(let reason):
            guard owesOnDefer else {
                // Nothing is queued and nothing is owed: the backstop simply does not run here. Said
                // plainly in the log, because "deferred" would promise a background task that is not
                // coming.
                log("re-score: backstop tick skipped while backgrounded — \(reason)")
                return
            }
            // Record the debt BEFORE scheduling. Without this the background task wakes, finds nothing
            // marked owed, and returns having done nothing — the deferral would silently drop the work
            // rather than move it.
            markRescoreOwed()
            log("re-score: deferred to a background task — \(reason)")
            schedule()
        case .run:
            await withAssertion(log: log, work: work)
        }
    }

    /// How many times the re-score execution assertion has expired in this process. A pass reads it at its
    /// start and end, so its cost line can say whether it outlived its background grant.
    private(set) static var assertionExpiries = 0

    /// CPU seconds this process has used, user plus system, across all threads. Process-wide, so it includes
    /// the BLE and UI work beside a pass; nil if the kernel refuses the read.
    nonisolated static func processCPUSeconds() -> Double? {
        var usage = rusage()
        guard getrusage(RUSAGE_SELF, &usage) == 0 else { return nil }
        func seconds(_ t: timeval) -> Double { Double(t.tv_sec) + Double(t.tv_usec) / 1_000_000 }
        return seconds(usage.ru_utime) + seconds(usage.ru_stime)
    }

    /// The ` processCpuTotal=<s>s` suffix for a log line: the process CPU total as read, one decimal, or `n/a`
    /// when the read failed. A cumulative total rather than a delta, so any two lines can be subtracted
    /// offline (for example hold start to hold end) and each line asserts only what it read.
    nonisolated static func processCpuField(_ cpuSeconds: Double?) -> String {
        " processCpuTotal=" + (cpuSeconds.map { String(format: "%.1fs", max(0, $0)) } ?? "n/a")
    }

    /// The dashboard-refresh timing line, with the process CPU total beside it.
    nonisolated static func refreshLogLine(milliseconds: Int, cpuSeconds: Double?) -> String {
        "refresh: 120 days in \(milliseconds)ms" + processCpuField(cpuSeconds)
    }

    /// Logged once when the `BGProcessingTask` handler begins, so a strap log shows whether the task ever ran.
    nonisolated static func processingTaskStartedLine(cpuSeconds: Double?) -> String {
        "re-score: processing task started" + processCpuField(cpuSeconds)
    }

    /// What a completed pass cost, and whether it outlived its background grant.
    ///
    /// The `re-score: done` duration is uptime, which keeps running while the process is suspended, so on
    /// its own it cannot separate a pass that was suspended and resumed across wakes from one that ran on
    /// past an expired assertion. CPU time beside it can: a pass that spends a small fraction of its elapsed
    /// time on CPU was mostly suspended, and `expired` says whether the assertion ran out on the way.
    nonisolated static func passCostLogLine(cpuSeconds: Double?, elapsedSeconds: Double,
                                            assertionExpiries: Int, backgroundedAtEnd: Bool) -> String {
        let cpu = cpuSeconds.map { String(format: "%.1fs", max(0, $0)) } ?? "n/a"
        let share = cpuSeconds.flatMap { elapsedSeconds > 0 ? Int((max(0, $0) / elapsedSeconds * 100).rounded()) : nil }
        return "re-score: cost cpu=\(cpu) elapsed=\(String(format: "%.1f", elapsedSeconds))s"
            + " cpuShare=\(share.map { "\($0)%" } ?? "n/a") assertionExpired=\(assertionExpiries)"
            + " backgrounded=\(backgroundedAtEnd)"
    }

    // MARK: - Pacing by process CPU

    /// Test seam: reads the process CPU total for a pacing sample.
    static var cpuProbe: () -> Double? = { processCPUSeconds() }

    /// Test seam: the uptime clock a pacing sample is stamped with, in seconds.
    static var uptimeProbe: () -> Double = { Double(DispatchTime.now().uptimeNanoseconds) / 1_000_000_000 }

    /// Test seam: how a pace point rests.
    static var restSleep: (Double) async -> Void = { seconds in
        _ = try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
    }

    /// Test seam: whether each rest is logged. Only under the Test Centre Display and Performance domain;
    /// there is no re-score domain.
    static var perRestLogEnabled: () -> Bool = { TestCentre.active(.display) }

    /// Process-CPU samples that `CPUPacingPolicy` reads the trailing window from. Recorded at pace points, on
    /// every hold poll, at drain end and after the dashboard refresh. Never cleared on backgrounding or after a
    /// hold: the CPU spent before either still counts against the kernel's window.
    private(set) static var cpuSamples: [CPUSample] = []

    /// What one pass's pacing did, for the `re-score: pacing` line.
    struct PassPacingStats: Equatable {
        var rests = 0
        var restTotal = 0.0
        /// The largest process CPU between one pace point's exit and the next one's entry; the policy's headroom.
        var maxGapCpu = 0.0
        /// The largest window read from samples alone, counted only when the window was measured: its anchor
        /// sample sits within `offloadHoldPollSeconds` before the window's start.
        var maxWindowCpuSampled = 0.0
        /// Samples whose window was only an upper bound (no sample near the window's start, so it holds CPU
        /// since launch or since a stale anchor) and so did not raise `maxWindowCpuSampled`.
        var unboundedWindows = 0
        var lastPointLabel: String?
        var lastPointCpu: Double?
    }

    /// The current pass's pacing, reset by `beginPassPacing`.
    private(set) static var passPacing = PassPacingStats()

    /// Starts a pass's pacing stats. Samples are kept: CPU from before the pass is still in the window.
    static func beginPassPacing() {
        passPacing = PassPacingStats()
    }

    static func resetCPUSamplesForTesting() {
        cpuSamples = []
        passPacing = PassPacingStats()
    }

    /// Appends a process-CPU sample on the uptime clock and prunes old ones. Records nothing, and returns nil,
    /// when the CPU read fails. Only a measured window raises `maxWindowCpuSampled`; an upper bound is counted
    /// in `unboundedWindows` instead, so the pacing line never reports a window it did not observe.
    @discardableResult
    static func recordCPUSample() -> CPUSample? {
        guard let cpu = cpuProbe() else { return nil }
        let sample = CPUSample(uptime: uptimeProbe(), cpu: cpu)
        if let window = CPUPacingPolicy.windowCPU(cpuSamples, now: sample) {
            let start = sample.uptime - CPUPacingPolicy.windowSeconds
            if let anchor = cpuSamples.last(where: { $0.uptime <= start }),
               anchor.uptime >= start - offloadHoldPollSeconds {
                passPacing.maxWindowCpuSampled = max(passPacing.maxWindowCpuSampled, window)
            } else {
                passPacing.unboundedWindows += 1
            }
        }
        cpuSamples = CPUPacingPolicy.pruned(cpuSamples + [sample], now: sample.uptime)
        return sample
    }

    /// Once per pass, beside `re-score: cost`.
    nonisolated static func pacingLogLine(_ s: PassPacingStats) -> String {
        func f(_ v: Double) -> String { String(format: "%.1f", v) }
        return "re-score: pacing processCpuBudget=\(f(CPUPacingPolicy.budgetSeconds))s/"
            + "\(Int(CPUPacingPolicy.windowSeconds))s rests=\(s.rests) restTotal=\(f(s.restTotal))s"
            + " maxGapCpu=\(f(s.maxGapCpu))s maxWindowCpuSampled=\(f(s.maxWindowCpuSampled))s"
            + " unboundedWindows=\(s.unboundedWindows)"
    }

    /// A pace point's entry: samples and measures the gap from the previous point's exit. Logs a gap above
    /// `gapLogThresholdSeconds`, naming both points, so a long unit can be found.
    private static func enterPacePoint(label: String) -> CPUSample? {
        let entry = recordCPUSample()
        if let entry, let from = passPacing.lastPointCpu {
            let gap = max(0, entry.cpu - from)
            passPacing.maxGapCpu = max(passPacing.maxGapCpu, gap)
            if gap > CPUPacingPolicy.gapLogThresholdSeconds {
                holdLog("re-score: process CPU gap \(String(format: "%.1f", gap))s between "
                        + "\(passPacing.lastPointLabel ?? "?") and \(label)")
            }
        }
        return entry
    }

    /// A pace point's exit, after any hold and rests, so neither counts toward the next gap.
    private static func exitPacePoint(label: String, sample: CPUSample?) {
        passPacing.lastPointLabel = label
        passPacing.lastPointCpu = sample?.cpu
    }

    /// The CPU policy's rest, the window it read, and whether the app is still backgrounded, in one main-actor
    /// hop. A hold or a rest can span a foregrounding, so the state is re-read here rather than trusted from
    /// the pace point's entry. The window ends at the newest sample, not at `now`: another caller (drain end,
    /// the refresh, a hold poll) may have recorded one since, and a window ending before it reads a series
    /// that goes backwards. A nil rest means there is no usable CPU reading.
    private static func restStep(now: CPUSample?) -> (rest: Double?, window: Double?, background: Bool) {
        let background = isBackgrounded
        guard let now else { return (nil, nil, background) }
        let end = cpuSamples.last ?? now
        return (CPUPacingPolicy.restSeconds(cpuSamples, now: end, headroom: passPacing.maxGapCpu),
                CPUPacingPolicy.windowCPU(cpuSamples, now: end), background)
    }

    /// Counts a rest that just ended, at the length actually slept, logs it when enabled, and takes the sample
    /// after it.
    private static func noteRest(_ seconds: Double, window: Double?) -> CPUSample? {
        passPacing.rests += 1
        passPacing.restTotal += seconds
        if perRestLogEnabled() {
            holdLog("re-score: pacing rest \(String(format: "%.1f", seconds))s window="
                    + (window.map { String(format: "%.1fs", $0) } ?? "n/a"))
        }
        return recordCPUSample()
    }

    /// Rest between units of re-score work when backgrounded, so the pass stays under iOS's background CPU
    /// limit instead of being killed by it. `CPUPacingPolicy` decides from measured process CPU, which also
    /// counts the drain, the refresh and BLE beside the pass; the wall-time rule
    /// (`RescoreBackgroundPolicy.restSeconds`) is the fallback when the CPU read fails. `mark` is the uptime the
    /// work since the last rest started at, in nanoseconds, read only by that fallback. It is reset after a
    /// hold, a rest, or in the foreground. `label` names this point in the gap line.
    ///
    /// In order: an entry sample closes the gap since the previous point; a backgrounded drain holds the pass,
    /// sampling every poll; then up to `maxRestsPerPacePoint` rests while the window is over budget and the app
    /// is still backgrounded, re-read before each rest. The foreground samples and never rests.
    nonisolated static func paceIfBackgrounded(since mark: inout UInt64, label: String) async {
        let (entry, background) = await MainActor.run { () -> (CPUSample?, Bool) in
            let entry = enterPacePoint(label: label)
            let background = isBackgrounded
            if !background { exitPacePoint(label: label, sample: entry) }
            return (entry, background)
        }
        guard background else {
            mark = DispatchTime.now().uptimeNanoseconds
            return
        }
        var exit = entry
        // An offload is draining while backgrounded: do no work at all until it ends. BLE keeps the process
        // awake, so the wait costs no CPU, and the drain's own decode and writes get the whole budget. The
        // window is not reset after it: the drain's CPU is exactly what the rests below must see.
        if await holdWhileOffloadActive() {
            mark = DispatchTime.now().uptimeNanoseconds
            exit = await MainActor.run { recordCPUSample() }
        }
        for _ in 0..<CPUPacingPolicy.maxRestsPerPacePoint {
            let (policyRest, window, background) = await MainActor.run { [exit] in restStep(now: exit) }
            // Foregrounded during the hold or a rest: never rest there, whatever the window holds.
            guard background else {
                mark = DispatchTime.now().uptimeNanoseconds
                break
            }
            let rest = policyRest ?? RescoreBackgroundPolicy.restSeconds(
                afterWorkSeconds: Double(DispatchTime.now().uptimeNanoseconds &- mark) / 1_000_000_000,
                isBackground: background)
            guard rest > 0 else { break }
            let sleep = await MainActor.run { restSleep }
            let restStart = DispatchTime.now().uptimeNanoseconds
            await sleep(rest)
            mark = DispatchTime.now().uptimeNanoseconds
            // A cancelled task (the processing task expired) returns from the sleep at once, so the rest is
            // counted as measured, not as requested.
            let slept = Double(mark &- restStart) / 1_000_000_000
            exit = await MainActor.run { noteRest(slept, window: window) }
            // The wall-time fallback rests once per point, as it always did. A cancelled task cannot rest.
            if policyRest == nil || Task.isCancelled { break }
        }
        await MainActor.run { exitPacePoint(label: label, sample: exit) }
    }

    /// Wait, without consuming CPU, while the app is backgrounded and an offload is draining. Returns whether
    /// it waited at all, so the caller can reset its work mark: time spent held is not work.
    /// `isHeld` defaults to the real condition and is a parameter only so a test can drive it, since
    /// `isBackgrounded` is always false on macOS.
    /// `onPoll` runs at every poll; it records a CPU sample, so the drain's CPU is in the pacing window.
    nonisolated static func holdWhileOffloadActive(
        pollSeconds: Double = offloadHoldPollSeconds,
        isHeld: @MainActor () -> Bool = { isBackgrounded && offloadDraining() },
        onPoll: @MainActor () -> Void = { recordCPUSample() }
    ) async -> Bool {
        guard await MainActor.run(body: { isHeld() }) else { return false }
        let heldSince = DispatchTime.now().uptimeNanoseconds
        await MainActor.run { holdLog("re-score: holding while an offload is in progress" + processCpuField(processCPUSeconds())) }
        while await MainActor.run(body: { onPoll(); return isHeld() }), !Task.isCancelled {
            try? await Task.sleep(nanoseconds: UInt64(pollSeconds * 1_000_000_000))
        }
        let heldSeconds = Int(Double(DispatchTime.now().uptimeNanoseconds &- heldSince) / 1_000_000_000)
        await MainActor.run { holdLog("re-score: hold ended, resuming (held \(heldSeconds)s)" + processCpuField(processCPUSeconds())) }
        return true
    }

    /// Hold an execution assertion for the duration of `work` so a SHORT pass is not suspended halfway.
    /// A long one still outlives the grant; the assertion's expiry handler is where that becomes visible
    /// in the log and where the work is escalated, rather than the process simply vanishing.
    private static func withAssertion(log: @escaping (String) -> Void, work: () async -> Void) async {
        #if os(iOS)
        let assertion = BackgroundAssertion()
        let taskID = UIApplication.shared.beginBackgroundTask(withName: "noop.rescore") {
            // iOS invokes this on the main thread when it is about to reclaim the assertion. The pass
            // itself cannot be cancelled from here — its heavy loop runs in a detached task, which does
            // not inherit cancellation — so do not pretend to stop it. Record the fact and escalate:
            // the owed mark is still set (only a completed pass clears it) and that is what the next
            // decision reads.
            MainActor.assumeIsolated {
                assertionExpiries += 1
                log("re-score: background time expired mid-pass — it resumes on the next wake (#1538)")
                schedule()
                assertion.end()
            }
        }
        assertion.store(taskID)
        await work()
        // Idempotent under the box's lock, so the expiry path and this one cannot double-end the task —
        // which UIKit treats as a programmer error — and cannot leak it either.
        assertion.end()
        #else
        await work()
        #endif
    }

    // MARK: - iOS background-processing plumbing

    #if os(iOS)
    static let taskIdentifier = (Bundle.main.bundleIdentifier ?? "com.noopapp.noop") + ".rescore"

    /// Register the handler. MUST be called from `StrandiOSApp.init()` before launch finishes, and the
    /// identifier MUST be listed in `BGTaskSchedulerPermittedIdentifiers`, or iOS never delivers the task.
    /// Safe to leave uncalled: `schedule()` fails gracefully and the foreground path still scores.
    /// `onExpire` reports iOS reclaiming the processing time before the pass finished. The pass keeps no
    /// record of it otherwise, so a strap log that simply stops mid-night cannot say why.
    static func register(perform operation: @escaping @MainActor () async -> Void,
                         onExpire: @escaping @MainActor () -> Void = {}) {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: taskIdentifier, using: nil) { task in
            LaunchSignals.shared.noteBackgroundTask()
            let completion = TaskCompletionGuard(task: task)
            let worker = Task { @MainActor in
                holdLog(processingTaskStartedLine(cpuSeconds: processCPUSeconds()))
                await operation()
                guard !Task.isCancelled else { return }
                // Re-arm only while work remains. A processing task is single-shot, and re-submitting
                // unconditionally would ask iOS for a wake on every install forever, including the ones
                // that never have anything to do.
                if isRescoreOwed { schedule() }
                completion.finish(success: !isRescoreOwed)
            }
            task.expirationHandler = {
                worker.cancel()
                Task { @MainActor in onExpire() }
                // The pass did not finish inside the processing budget either. Ask for another rather
                // than dropping the work, and report the failure so iOS's own scheduling heuristics see
                // it honestly instead of being told this succeeded.
                schedule()
                completion.finish(success: false)
            }
        }
    }

    /// Keep exactly one pending request, so calling this from several places is idempotent and also
    /// repairs a request the system discarded.
    static func schedule() {
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskIdentifier)
        let request = BGProcessingTaskRequest(identifier: taskIdentifier)
        // Neither is required. Network is irrelevant to an offline app, and demanding external power
        // would strand the work for anyone who does not charge overnight — the exact population most
        // likely to be wearing the strap continuously.
        request.requiresNetworkConnectivity = false
        request.requiresExternalPower = false
        try? BGTaskScheduler.shared.submit(request)
    }

    /// Holds the background-task identifier so the normal path and the expiry handler can each try to end
    /// it while exactly one of them succeeds. UIKit treats a double `endBackgroundTask` as a programmer
    /// error and a never-ended one as grounds for killing the app, so neither may be left to ordering.
    /// Plain lock rather than actor isolation, matching `TaskCompletionGuard` below.
    private final class BackgroundAssertion: @unchecked Sendable {
        private let lock = NSLock()
        private var id: UIBackgroundTaskIdentifier = .invalid

        func store(_ newID: UIBackgroundTaskIdentifier) {
            lock.lock()
            defer { lock.unlock() }
            id = newID
        }

        @MainActor func end() {
            lock.lock()
            let current = id
            id = .invalid
            lock.unlock()
            guard current != .invalid else { return }
            UIApplication.shared.endBackgroundTask(current)
        }
    }

    /// Guards `setTaskCompleted` against being called twice — once normally and once from the expiration
    /// handler — which `BGTaskScheduler` treats as a programmer error. Plain lock rather than actor
    /// isolation: iOS can invoke the expiration handler on a different queue. Mirrors the guard in
    /// `ScheduledDebugExport`.
    private final class TaskCompletionGuard: @unchecked Sendable {
        private let task: BGTask
        private let lock = NSLock()
        private var finished = false

        init(task: BGTask) { self.task = task }

        func finish(success: Bool) {
            lock.lock()
            defer { lock.unlock() }
            guard !finished else { return }
            finished = true
            task.setTaskCompleted(success: success)
        }
    }
    #else
    /// macOS has no background-task scheduler and no suspension deadline — nothing to schedule.
    static func schedule() {}
    #endif
}
