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
            owedToken: { nil },
            refresh: { order.append("refresh") },
            settleDeferredRescore: { _ in order.append("settle") })
        XCTAssertEqual(order, ["endGrace", "refresh", "settle"])
    }

    // MARK: Settling after the refresh

    private let schedulerKeys = [RescoreBackgroundScheduler.owedKey,
                                 RescoreBackgroundScheduler.owedTokenKey,
                                 RescoreBackgroundScheduler.owedAfterCompletedPassKey,
                                 RescoreBackgroundScheduler.lastAttemptStartedAtKey]
    private var savedDefaults: [String: Any] = [:]
    private var savedSignalAt: UInt64?

    override func setUp() {
        super.setUp()
        savedDefaults = [:]
        for k in schedulerKeys {
            if let v = UserDefaults.standard.object(forKey: k) { savedDefaults[k] = v }
            UserDefaults.standard.removeObject(forKey: k)
        }
        savedSignalAt = RescoreBackgroundScheduler.lastOffloadSignalAt
        RescoreBackgroundScheduler.lastOffloadSignalAt = nil
    }

    override func tearDown() {
        for k in schedulerKeys {
            if let v = savedDefaults[k] { UserDefaults.standard.set(v, forKey: k) }
            else { UserDefaults.standard.removeObject(forKey: k) }
        }
        RescoreBackgroundScheduler.lastOffloadSignalAt = savedSignalAt
        super.tearDown()
    }

    /// Backgrounded, the last pass started 10 min ago, a drain ends: the refresh's gated re-score defers on
    /// the spacing check and mints a fresh debt. The settle step must not turn that debt into a forced pass,
    /// or every drain inside the spacing window would force a full re-score.
    func testBackgroundedDrainEndInsideSpacingDoesNotForceAPass() async {
        UserDefaults.standard.set(Date().timeIntervalSince1970 - 10 * 60,
                                  forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        var analyzed = 0
        var settled = 0
        await DrainRefreshWiring.handleDrainEnded(
            endGrace: { RescoreBackgroundScheduler.noteDrainEnded() },
            owedToken: { RescoreBackgroundScheduler.currentOwedToken },
            refresh: {
                await RescoreBackgroundScheduler.run(isBackground: true, log: { _ in }) { analyzed += 1 }
            },
            settleDeferredRescore: { _ in settled += 1 })
        XCTAssertEqual(analyzed, 0)
        XCTAssertEqual(settled, 0)
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed, "the deferral keeps its debt for a later settle")
    }

    /// Backgrounded, the last attempt 45 min ago, a deferral left a debt, the fingerprint equals the
    /// watermark so the refresh's gated pass skipped and the token is unchanged. The drain-end settle must
    /// ask the fingerprint (skipIfUnchanged: true), never force a pass.
    func testDrainEndSettleNeverForcesAPass() async {
        UserDefaults.standard.set(Date().timeIntervalSince1970 - 45 * 60,
                                  forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        RescoreBackgroundScheduler.markRescoreOwed()
        XCTAssertFalse(RescoreBackgroundScheduler.isOwedAfterCompletedPass, "a deferral debt is unproven")
        var analyzeCalls: [(skip: Bool, label: String)] = []
        var logs: [String] = []
        await DrainRefreshWiring.handleDrainEnded(
            endGrace: {},
            owedToken: { RescoreBackgroundScheduler.currentOwedToken },
            refresh: {},
            settleDeferredRescore: { gated in
                await DrainRefreshWiring.settleOwedRescore(
                    gated: gated, computing: false, log: { logs.append($0) },
                    analyze: { analyzeCalls.append(($0, $1)) })
            })
        XCTAssertEqual(analyzeCalls.count, 1)
        XCTAssertTrue(analyzeCalls.allSatisfy { $0.skip }, "no forced pass from a drain end")
        XCTAssertEqual(analyzeCalls.map(\.label), ["drain-end-gated"])
        XCTAssertFalse(logs.joined().contains("could not finish"), "the log must not claim an interruption")
    }

    /// The foreground and BGTask callers keep forcing an unproven debt.
    func testUngatedSettleStillForcesAnUnprovenDebt() async {
        RescoreBackgroundScheduler.markRescoreOwed()
        var skips: [Bool] = []
        await DrainRefreshWiring.settleOwedRescore(gated: false, computing: false, log: { _ in },
                                                   analyze: { s, _ in skips.append(s) })
        XCTAssertEqual(skips, [false])
    }

    /// A debt that existed before the drain ended, and that the refresh left alone, is still settled here.
    func testDebtOwedBeforeTheDrainEndedIsStillSettled() async {
        RescoreBackgroundScheduler.markRescoreOwed()
        var settled = 0
        await DrainRefreshWiring.handleDrainEnded(
            endGrace: {},
            owedToken: { RescoreBackgroundScheduler.currentOwedToken },
            refresh: {},
            settleDeferredRescore: { _ in settled += 1 })
        XCTAssertEqual(settled, 1)
    }

    /// A disconnect assigns `backfilling = false` while it is already false; only a real fall stamps the grace.
    func testOnlyARealFallOfBackfillingNotesTheOffloadFall() {
        let live = LiveState()
        var falls = 0
        let bag = DrainRefreshWiring.subscribeOffloadFall(to: live) { falls += 1 }
        live.backfilling = false
        XCTAssertEqual(falls, 0, "a false over false is not an edge")
        live.backfilling = true
        XCTAssertEqual(falls, 0)
        live.backfilling = false
        XCTAssertEqual(falls, 1)
        live.backfilling = false
        XCTAssertEqual(falls, 1)
        withExtendedLifetime(bag) {}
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
        XCTAssertTrue(live.log.contains { $0.contains("Backfill: drain ended (auto-continue cap) processCpuTotal=") },
                      "the drain-end line carries the process CPU total")
    }

    // MARK: Call sites in BLEManager (source guards)

    /// `BLEManager` is not drivable without a radio, so these read its source, in the style of
    /// `StrapConsoleMirrorTests`: a drain end that is never published compiles, passes every test above, and
    /// leaves a drained backlog unscored until the next foreground.
    private func bleManagerSource() throws -> String {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        return try String(contentsOf: root.appendingPathComponent("Strand/BLE/BLEManager.swift"), encoding: .utf8)
    }

    func testEveryDrainEndSiteInBLEManagerPublishes() throws {
        let src = try bleManagerSource()
        for site in ["publishDrainEnded(reason: \"disconnected\")",
                     "publishDrainEnded(reason: \"aborted\")",
                     "publishDrainEnded(reason: \"re-kick did not start\")",
                     "publishDrainEnded(reason: count >= BackfillContinuation.defaultMaxAutoContinues"] {
            XCTAssertEqual(src.components(separatedBy: site).count - 1, 1,
                           "expected exactly one drain-end publish at: \(site)")
        }
        let calls = src.components(separatedBy: "publishDrainEnded(reason:").count - 1
        XCTAssertEqual(calls, 5, "four sites plus the declaration; a new end site must be added to this guard")
    }

    /// The disconnect publish has to follow the reset of `backfilling`, or the gate is consulted while the
    /// manager still reads as draining.
    func testDisconnectPublishesAfterResettingBackfilling() throws {
        let src = try bleManagerSource()
        let site = try XCTUnwrap(src.range(of: "publishDrainEnded(reason: \"disconnected\")"))
        let before = String(src[..<site.lowerBound].suffix(900))
        XCTAssertTrue(before.contains("state.backfilling = false"))
    }
}
