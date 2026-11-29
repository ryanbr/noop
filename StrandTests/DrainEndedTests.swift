import XCTest
import Combine
@testable import Strand

/// Pins the drain-ended refresh contract (#1538, follow-up to the held background re-score).
///
/// The dashboard refresh and the owed re-score used to hang off a debounced `lastSyncedAt` change. The
/// connect-time seed of a persisted value produced that change on every launch, so every launch refreshed
/// and re-scored within seconds of connecting, and a WHOOP drain split into many `HISTORY_COMPLETE` slices
/// could not say when it was actually done. `BLEManager` now publishes one explicit event where a drain
/// really ends; these tests drive `LiveState` and the wiring `AppModel` installs, with spies in place of
/// the refresh and re-score work.
@MainActor
final class DrainEndedTests: XCTestCase {

    /// Short enough to keep the suite fast, long enough that a debounce still has something to suppress.
    private let debounce: TimeInterval = 0.05
    /// Several debounce windows, so "no refresh" means none arrived rather than none arrived yet.
    private let settle: UInt64 = 400_000_000

    private final class Spy {
        var ouraRefreshes = 0
        var drainRefreshes = 0
    }

    private func makeWired() -> (LiveState, Spy, [AnyCancellable]) {
        let live = LiveState()
        let spy = Spy()
        let bag = DrainRefreshWiring.subscribe(
            to: live,
            ouraDebounce: debounce,
            refreshOnOuraStamp: { spy.ouraRefreshes += 1 },
            onDrainEnded: { spy.drainRefreshes += 1 })
        return (live, spy, bag)
    }

    private func total(_ spy: Spy) -> Int { spy.ouraRefreshes + spy.drainRefreshes }

    /// The case this whole change exists for: the persisted value seeded at connect is not a sync.
    func testSeedDoesNotRefresh() async throws {
        let (live, spy, bag) = makeWired()
        live.lastSync = LastSync(at: 1, source: .seed)
        try await Task.sleep(nanoseconds: settle)
        XCTAssertEqual(total(spy), 0)
        withExtendedLifetime(bag) {}
    }

    func testDrainEndedRefreshesInForeground() async throws {
        let (live, spy, bag) = makeWired()
        live.noteDrainEnded(reason: "caught up")
        try await Task.sleep(nanoseconds: settle)
        XCTAssertEqual(spy.drainRefreshes, 1)
        XCTAssertEqual(spy.ouraRefreshes, 0)
        withExtendedLifetime(bag) {}
    }

    /// The grace ends first, so the refresh's own gated re-score is not held by a drain that is over; then
    /// the refresh runs before the owed re-score, so the re-score reads the freshly drained rows.
    func testHandleDrainEndedEndsGraceThenRefreshesThenSettles() async {
        var order: [String] = []
        await DrainRefreshWiring.handleDrainEnded(
            endGrace: { order.append("endGrace") },
            refresh: { order.append("refresh") },
            settleDeferredRescore: { order.append("settle") })
        XCTAssertEqual(order, ["endGrace", "refresh", "settle"])
    }

    // MARK: DrainEndGate (the latch BLEManager.publishDrainEnded consults)

    /// A disconnect or abort with no offload session behind it is not a drain end.
    func testGateNoEndWhenNoSessionRan() {
        var gate = DrainEndGate()
        XCTAssertFalse(gate.takeEnd())
    }

    func testGateOneEndPerDrain() {
        var gate = DrainEndGate()
        gate.sessionStarted()
        gate.sessionStarted()   // an auto-continued second session of the same drain
        XCTAssertTrue(gate.takeEnd())
        XCTAssertFalse(gate.takeEnd())   // e.g. the disconnect that follows an abort
    }

    func testGateNewSessionRearms() {
        var gate = DrainEndGate()
        gate.sessionStarted()
        XCTAssertTrue(gate.takeEnd())
        gate.sessionStarted()
        XCTAssertTrue(gate.takeEnd())
        XCTAssertFalse(gate.takeEnd())
    }

    /// The Oura drain never emits a drain-ended event, so its stamp keeps driving the refresh.
    func testOuraStampStillRefreshes() async throws {
        let (live, spy, bag) = makeWired()
        live.lastSync = LastSync(at: 1, source: .oura)
        try await Task.sleep(nanoseconds: settle)
        XCTAssertEqual(spy.ouraRefreshes, 1)
        XCTAssertEqual(spy.drainRefreshes, 0)
        withExtendedLifetime(bag) {}
    }

    /// A `HISTORY_COMPLETE` slice mid-chain stamps `.whoop`; only the drain-ended event owns WHOOP refreshes.
    func testWhoopStampAloneDoesNotRefresh() async throws {
        let (live, spy, bag) = makeWired()
        live.lastSync = LastSync(at: 1, source: .whoop)
        try await Task.sleep(nanoseconds: settle)
        XCTAssertEqual(total(spy), 0)
        withExtendedLifetime(bag) {}
    }

    /// The seed must not swallow a later Oura stamp: filtering on source, not on "first value only".
    func testOuraStampAfterSeedStillRefreshes() async throws {
        let (live, spy, bag) = makeWired()
        live.lastSync = LastSync(at: 1, source: .seed)
        live.lastSync = LastSync(at: 2, source: .oura)
        try await Task.sleep(nanoseconds: settle)
        XCTAssertEqual(spy.ouraRefreshes, 1)
        withExtendedLifetime(bag) {}
    }

    /// One publish carries the time and the source together, and the old readers keep working.
    func testLastSyncedAtIsDerivedFromLastSync() {
        let live = LiveState()
        XCTAssertNil(live.lastSyncedAt)
        live.lastSync = LastSync(at: 42, source: .whoop)
        XCTAssertEqual(live.lastSyncedAt, 42)
    }

    func testNoteDrainEndedCountsAndLogsItsReason() {
        let live = LiveState()
        XCTAssertEqual(live.drainEndedCount, 0)
        live.noteDrainEnded(reason: "auto-continue cap")
        XCTAssertEqual(live.drainEndedCount, 1)
        XCTAssertTrue(live.log.contains { $0.contains("Backfill: drain ended (auto-continue cap)") })
    }
}
