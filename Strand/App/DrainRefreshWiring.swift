import Foundation
import Combine

/// What triggers the dashboard refresh and the owed re-score after strap data lands (#1538).
///
/// Lives apart from `AppModel` so the two subscriptions can be driven by a test with spies, without
/// building the BLE stack, the store and the engines `AppModel.init` creates.
///
/// - A WHOOP drain refreshes on `LiveState.drainEndedCount`, the one explicit event `BLEManager` publishes
///   where a drain really ends. A `HISTORY_COMPLETE` slice mid-chain (`.whoop`) does not refresh, and nor
///   does the value seeded from defaults at connect (`.seed`), which used to refresh on every launch.
/// - An Oura drain has no such event, so its stamp (`.oura`) keeps driving the refresh, through the same
///   debounce the shared stamp always had.
@MainActor
enum DrainRefreshWiring {
    static func subscribe(to live: LiveState,
                          ouraDebounce: TimeInterval = 2,
                          refreshOnOuraStamp: @escaping () async -> Void,
                          onDrainEnded: @escaping () async -> Void) -> [AnyCancellable] {
        let oura = live.$lastSync
            .dropFirst()
            .compactMap { $0 }
            .filter { $0.source == .oura }
            .map(\.at)
            .removeDuplicates()
            .debounce(for: .seconds(ouraDebounce), scheduler: DispatchQueue.main)
            .sink { _ in Task { await refreshOnOuraStamp() } }
        let drain = live.$drainEndedCount
            .dropFirst()
            .sink { _ in Task { await onDrainEnded() } }
        return [oura, drain]
    }

    /// Calls `onFell` on each real true-to-false edge of `live.backfilling`. A disconnect assigns false
    /// unconditionally, which is not a chunk boundary and must not stamp the scheduler's grace window.
    static func subscribeOffloadFall(to live: LiveState, onFell: @escaping () -> Void) -> AnyCancellable {
        live.$backfilling
            .removeDuplicates()
            .dropFirst()
            .sink { raw in if !raw { onFell() } }
    }

    /// What a drain end does, in order: end the scheduler's grace window, refresh the dashboard, then settle
    /// the re-score the drain deferred while it ran. The grace goes first because the refresh runs its own
    /// gated re-score through `RescoreBackgroundScheduler.run`: left up, it would still read "an offload is
    /// in progress" for the grace window after `backfilling` fell and defer.
    ///
    /// The settle runs only for a debt that existed BEFORE the refresh. If the refresh's own gated re-score
    /// deferred (spacing or cooldown) it minted a fresh owed token, and settling that one would bypass the
    /// very check that just said "not yet", forcing a full pass on every drain. `owedToken` reads the current
    /// token; a changed one means the refresh minted it. `AppModel` passes its real work; a test passes spies.
    /// The settle is always asked for in gated mode (`true`): the choice lives here, not at the call site,
    /// so a test of this function fails if a drain end ever forces a pass again.
    static func handleDrainEnded(endGrace: () -> Void,
                                 owedToken: () -> String?,
                                 refresh: () async -> Void,
                                 settleDeferredRescore: (_ gated: Bool) async -> Void) async {
        endGrace()
        let before = owedToken()
        await refresh()
        let after = owedToken()
        guard after == before else { return }
        await settleDeferredRescore(true)
    }

    /// Settles an owed re-score. `gated` is the drain-end path: it asks the #1146 fingerprint whether any
    /// input moved, so a drain that banked nothing new does not force a 21-day pass in the background.
    /// The foreground and BGTask callers pass `false` and force an unproven debt, because they are the moment
    /// to finish a pass an earlier attempt may have left unfinished. A debt left by a completed pass is gated
    /// on the fingerprint either way (#2238).
    ///
    /// `analyze` receives `(skipIfUnchanged, triggerLabel)`. A test passes a spy; `AppModel` passes the engine.
    /// Returns whether a pass was started, so the caller can skip its post-pass publishing when nothing ran.
    @discardableResult
    static func settleOwedRescore(gated: Bool,
                                  computing: Bool,
                                  log: (String) -> Void,
                                  analyze: (Bool, String) async -> Void) async -> Bool {
        // A pass already running holds the owed mark itself and settles it when it finishes; forcing
        // another would only queue a second full pass behind it.
        guard RescoreBackgroundScheduler.isRescoreOwed, !computing else { return false }
        // #2238: force only when the debt is UNPROVEN. A pass that completed and was merely outvoted by a
        // newer token did advance the watermark, so the fingerprint answers the question.
        let fromCompletedPass = RescoreBackgroundScheduler.isOwedAfterCompletedPass
        let skipIfUnchanged = gated || fromCompletedPass
        let label = gated ? "drain-end-gated" : (fromCompletedPass ? "resume-gated" : "resume-forced")
        log("re-score: settling an owed re-score (#1538)"
            + (gated ? ", gated on the fingerprint at the drain end (#1146)" : "")
            + (fromCompletedPass ? ", debt is from a completed pass (#2238)" : ""))
        await analyze(skipIfUnchanged, label)
        return true
    }
}
