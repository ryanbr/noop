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

    /// What a drain end does, in order: end the scheduler's grace window, refresh the dashboard, then settle
    /// the re-score the drain deferred while it ran. The grace goes first because the refresh runs its own
    /// gated re-score through `RescoreBackgroundScheduler.run`: left up, it would still read "an offload is
    /// in progress" for the 8 s after `backfilling` fell, defer, and hand the settle step a debt that forces
    /// a full pass past the spacing and cooldown checks. `AppModel` passes its real work; a test passes
    /// spies and asserts the order.
    static func handleDrainEnded(endGrace: () -> Void,
                                 refresh: () async -> Void,
                                 settleDeferredRescore: () async -> Void) async {
        endGrace()
        await refresh()
        await settleDeferredRescore()
    }
}
