import XCTest
import WhoopStore
@testable import Strand

/// Pins the #899-A forced-rescore re-arm contract in `IntelligenceEngine.analyzeRecent`.
///
/// THE BUG: `analyzeRecent` opens with `guard !computing else { return }`. A `force: true` post-backfill
/// recompute (AppModel kicks one off after a sync) that arrives while a 15-min idle tick already holds the
/// `computing` lock was SILENTLY DROPPED, so a freshly-synced WHOOP 5.0 night intermittently never got
/// re-scored until the next cycle and Today fell back to the last scored day.
///
/// THE FIX: a dropped FORCED call sets `pendingForcedRescore`; the in-flight pass's `defer` clears the flag
/// and re-invokes `analyzeRecent(force: true)` ONCE. A NON-forced idle tick is still safely dropped (the
/// running pass already covers the same window). The flag is cleared BEFORE the re-invoke (a single re-arm),
/// so a quiet pass cannot recurse and a forced call landing DURING the re-invoke re-arms it again , exactly
/// once per genuinely-dropped force.
///
/// The engine's re-arm is a tiny `(computing, force) → drop | rearm` state machine plus a "rerun once when
/// the flag is set at defer time" rule. The model tests below pin that decision table in isolation (a forced
/// call during an in-flight pass schedules EXACTLY ONE rerun, a non-forced one schedules NONE, and the re-arm
/// can never loop), and `testEngineQueuesOneFollowUpForOverlappingForcedCalls` drives the real
/// `IntelligenceEngine` over an in-memory store to pin the wiring itself. Mirrors the Android no-op rationale: Android
/// has no shared `computing` lock (the forced post-backfill rescore runs on its own ioScope coroutine and is
/// never dropped), so there is nothing to re-arm there.
final class IntelligenceForcedRescoreRearmTests: XCTestCase {

    /// A faithful model of the engine's re-arm state machine. Each method mirrors one decision in
    /// `analyzeRecent`: the entry guard and the `defer`. `reruns` counts how many times the `defer` would
    /// re-invoke `analyzeRecent(force: true)`.
    private struct RearmModel {
        private(set) var computing = false
        private(set) var pendingForcedRescore = false
        private(set) var reruns = 0

        /// `guard !computing else { if force { pendingForcedRescore = true }; return }`.
        /// Returns true when the call proceeds into the body (took the lock); false when it was dropped
        /// (and, if forced, re-armed). A proceeding call sets `computing = true`.
        mutating func enter(force: Bool) -> Bool {
            if computing {
                if force { pendingForcedRescore = true }
                return false
            }
            computing = true
            return true
        }

        /// The body's `defer`: clear the lock, then if a forced rescore was dropped while we held it,
        /// clear the flag (single re-arm) and re-invoke once. The re-invoke runs its OWN enter()/leave()
        /// so a nested re-arm is modelled too.
        mutating func leave() {
            computing = false
            if pendingForcedRescore {
                pendingForcedRescore = false
                reruns += 1
                // The re-invoke is `analyzeRecent(force: true)`: it re-enters (lock is free now) and leaves.
                if enter(force: true) { leave() }
            }
        }
    }

    /// A forced call dropped while a pass is in-flight schedules EXACTLY ONE rerun.
    func testForcedCallDuringInFlightPassSchedulesExactlyOneRerun() {
        var m = RearmModel()
        XCTAssertTrue(m.enter(force: true))          // idle tick / first pass takes the lock
        XCTAssertFalse(m.enter(force: true))         // a forced post-sync call lands mid-flight → dropped + re-armed
        XCTAssertTrue(m.pendingForcedRescore)
        m.leave()                                    // the in-flight pass finishes → re-arms once
        XCTAssertEqual(m.reruns, 1, "a dropped forced call must trigger exactly one rerun")
        XCTAssertFalse(m.pendingForcedRescore, "the flag is cleared by the single re-arm")
        XCTAssertFalse(m.computing, "the lock is released after the rerun")
    }

    /// A NON-forced idle tick dropped while a pass is in-flight is NOT re-armed (the running pass already
    /// covers the same window) , so no rerun, no wasted recompute.
    func testNonForcedCallDuringInFlightPassIsNotRearmed() {
        var m = RearmModel()
        XCTAssertTrue(m.enter(force: true))
        XCTAssertFalse(m.enter(force: false))        // a non-forced idle tick lands mid-flight → dropped, NOT re-armed
        XCTAssertFalse(m.pendingForcedRescore)
        m.leave()
        XCTAssertEqual(m.reruns, 0)
    }

    /// A pass with NOTHING dropped while it ran re-arms NOTHING , the re-arm can't fire spuriously.
    func testQuietPassDoesNotRerun() {
        var m = RearmModel()
        XCTAssertTrue(m.enter(force: true))
        m.leave()
        XCTAssertEqual(m.reruns, 0)
        XCTAssertFalse(m.pendingForcedRescore)
        XCTAssertFalse(m.computing)
    }

    /// Many forced calls piling up against ONE in-flight pass collapse to a SINGLE rerun (the flag is a
    /// boolean latch, not a counter) , the re-arm bounds the extra work to one pass, never a storm.
    func testMultipleDroppedForcedCallsCollapseToOneRerun() {
        var m = RearmModel()
        XCTAssertTrue(m.enter(force: true))
        for _ in 0..<5 { XCTAssertFalse(m.enter(force: true)) }   // five forced calls all land mid-flight
        m.leave()
        XCTAssertEqual(m.reruns, 1, "the boolean latch collapses N dropped forces to one rerun")
    }

    /// The single re-arm terminates: a forced call that lands DURING the re-invoke re-arms exactly once more
    /// (one extra pass), and once nothing new lands the chain stops , it can never recurse unbounded.
    func testReArmTerminatesAndDoesNotLoop() {
        var m = RearmModel()
        XCTAssertTrue(m.enter(force: true))
        XCTAssertFalse(m.enter(force: true))         // one forced call dropped against the first pass
        m.leave()                                    // re-arms once; the re-invoke runs to completion cleanly
        XCTAssertEqual(m.reruns, 1)
        XCTAssertFalse(m.pendingForcedRescore)
        XCTAssertFalse(m.computing)                  // settled , no lingering lock, no further reruns queued
    }

    // MARK: - The follow-up goes through the scheduler

    /// Drives the same call the engine's `defer` makes: a follow-up routed through
    /// `RescoreBackgroundScheduler.run` while backgrounded with a drain running is deferred and leaves the
    /// work owed, rather than starting a second `analyzeRecent`. Scheduler half only; the engine half (that
    /// the `defer` actually calls the scheduler) is `testBackgroundedFollowUpDefersWhileAnOffloadDrains`.
    @MainActor
    func testFollowUpGoesThroughScheduler() async {
        let defaults = UserDefaults.standard
        let savedOwed = defaults.object(forKey: RescoreBackgroundScheduler.owedKey)
        let savedAttempt = defaults.object(forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        let savedProvider = RescoreBackgroundScheduler.offloadActive
        defaults.removeObject(forKey: RescoreBackgroundScheduler.owedKey)
        defaults.removeObject(forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey)
        RescoreBackgroundScheduler.offloadActive = { true }
        defer {
            RescoreBackgroundScheduler.offloadActive = savedProvider
            if let savedOwed { defaults.set(savedOwed, forKey: RescoreBackgroundScheduler.owedKey) }
            else { defaults.removeObject(forKey: RescoreBackgroundScheduler.owedKey) }
            if let savedAttempt { defaults.set(savedAttempt, forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey) }
            else { defaults.removeObject(forKey: RescoreBackgroundScheduler.lastAttemptStartedAtKey) }
        }

        var secondPasses = 0
        var logged: [String] = []
        await RescoreBackgroundScheduler.run(isBackground: true, passInProgress: false,
                                             log: { logged.append($0) }) { secondPasses += 1 }

        XCTAssertEqual(secondPasses, 0, "a backgrounded follow-up must not run beside a drain")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed)
        XCTAssertTrue(logged.first?.contains("deferred") == true, logged.first ?? "")
    }

    /// Two forced calls overlap on the real engine: the second lands while the first holds `computing`, is
    /// queued rather than dropped, and the first pass's `defer` runs exactly ONE follow-up pass, after which
    /// the engine settles with `computing == false`. Counted by the `re-score: done` line every completed
    /// pass emits. Runs foregrounded, so this proves the queue-and-run-once wiring (including the log that
    /// says the trigger was queued); the backgrounded deferral is `testBackgroundedFollowUpDefersWhileAnOffloadDrains`.
    @MainActor
    func testEngineQueuesOneFollowUpForOverlappingForcedCalls() async throws {
        let defaults = UserDefaults.standard
        let keys = ["noop.analyzeWatermark", RescoreBackgroundScheduler.owedKey,
                    RescoreBackgroundScheduler.owedTokenKey, RescoreBackgroundScheduler.lastPassSecondsKey,
                    RescoreBackgroundScheduler.lastAttemptStartedAtKey,
                    RescoreBackgroundScheduler.owedAfterCompletedPassKey]
        let saved = keys.map { ($0, defaults.object(forKey: $0)) }
        defer {
            for (key, value) in saved {
                if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            }
        }
        for key in keys { defaults.removeObject(forKey: key) }

        let store = try await WhoopStore.inMemory()
        let repo = Repository(deviceId: "test")
        repo.setStoreForTesting(store)
        let engine = IntelligenceEngine(repo: repo, profile: ProfileStore(), deviceId: "test")
        var logged: [String] = []
        engine.diagnosticSink = { line, _ in logged.append(line) }
        func completedPasses() -> Int { logged.filter { $0.hasPrefix("re-score: done") }.count }

        let first = Task { @MainActor in await engine.analyzeRecent(maxDays: 2, force: true) }
        // `computing` is claimed synchronously by the first call, before its first await.
        var spins = 0
        while !engine.computing && spins < 1000 { await Task.yield(); spins += 1 }
        XCTAssertTrue(engine.computing, "the first pass should be holding the lock")
        await engine.analyzeRecent(maxDays: 2, force: true)   // lands mid-pass: queued, not run
        await first.value

        // The follow-up is a detached Task launched from the first pass's defer; wait for it to settle.
        spins = 0
        while (completedPasses() < 2 || engine.computing) && spins < 5000 {
            try await Task.sleep(nanoseconds: 2_000_000); spins += 1
        }
        // Give a spurious third pass the chance to appear before asserting there is none.
        try await Task.sleep(nanoseconds: 200_000_000)

        XCTAssertEqual(completedPasses(), 2, "the first pass plus exactly one follow-up; log: \(logged)")
        XCTAssertFalse(engine.computing, "the engine settles once the follow-up finishes")
        XCTAssertEqual(logged.filter { $0.hasPrefix("re-score: queued behind") }.count, 1,
                       "the mid-pass trigger is announced once")
    }

    /// The follow-up fix on the real engine: with the app backgrounded and an offload draining, the follow-up the
    /// first pass's `defer` queues goes through `RescoreBackgroundScheduler.run`, is deferred and left owed,
    /// and no second pass runs. Reverting the `defer` to a bare `analyzeRecent` call fails this: a second
    /// `re-score: done` appears and nothing is logged as deferred.
    ///
    /// The drain signal reads true only once the first pass has released `computing`, so the first pass,
    /// which is not routed through the scheduler, does not hold at its own pace points; the follow-up is
    /// launched after that release and so meets the drain.
    @MainActor
    func testBackgroundedFollowUpDefersWhileAnOffloadDrains() async throws {
        let defaults = UserDefaults.standard
        let keys = ["noop.analyzeWatermark", RescoreBackgroundScheduler.owedKey,
                    RescoreBackgroundScheduler.owedTokenKey, RescoreBackgroundScheduler.lastPassSecondsKey,
                    RescoreBackgroundScheduler.lastAttemptStartedAtKey,
                    RescoreBackgroundScheduler.owedAfterCompletedPassKey]
        let saved = keys.map { ($0, defaults.object(forKey: $0)) }
        let savedProvider = RescoreBackgroundScheduler.offloadActive
        let savedStamp = RescoreBackgroundScheduler.lastOffloadSignalAt
        let savedProbe = RescoreBackgroundScheduler.cpuProbe
        let savedRestSleep = RescoreBackgroundScheduler.restSleep
        defer {
            for (key, value) in saved {
                if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            }
            RescoreBackgroundScheduler.offloadActive = savedProvider
            RescoreBackgroundScheduler.isBackgroundedOverride = nil
            RescoreBackgroundScheduler.lastOffloadSignalAt = savedStamp
            RescoreBackgroundScheduler.cpuProbe = savedProbe
            RescoreBackgroundScheduler.restSleep = savedRestSleep
            RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        }
        // The backgrounded pass paces by process CPU. The test process has used far more than the budget, so a
        // real probe would rest up to a minute per pace point for real. A flat probe reads an idle window.
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        RescoreBackgroundScheduler.cpuProbe = { 0 }
        RescoreBackgroundScheduler.restSleep = { _ in }
        for key in keys { defaults.removeObject(forKey: key) }
        RescoreBackgroundScheduler.lastOffloadSignalAt = nil

        let store = try await WhoopStore.inMemory()
        let repo = Repository(deviceId: "test")
        repo.setStoreForTesting(store)
        let engine = IntelligenceEngine(repo: repo, profile: ProfileStore(), deviceId: "test")
        var logged: [String] = []
        engine.diagnosticSink = { line, _ in logged.append(line) }
        func completedPasses() -> Int { logged.filter { $0.hasPrefix("re-score: done") }.count }

        RescoreBackgroundScheduler.isBackgroundedOverride = true
        RescoreBackgroundScheduler.offloadActive = { !engine.computing }

        let first = Task { @MainActor in await engine.analyzeRecent(maxDays: 2, force: true) }
        var spins = 0
        while !engine.computing && spins < 1000 { await Task.yield(); spins += 1 }
        XCTAssertTrue(engine.computing, "the first pass should be holding the lock")
        await engine.analyzeRecent(maxDays: 2, force: true)   // lands mid-pass: queued
        await first.value

        // Wait for the follow-up Task to reach the scheduler and log its deferral.
        spins = 0
        while !logged.contains(where: { $0.contains("deferred to a background task") }) && spins < 5000 {
            try await Task.sleep(nanoseconds: 2_000_000); spins += 1
        }
        // Give a spurious second pass the chance to appear before asserting there is none.
        try await Task.sleep(nanoseconds: 200_000_000)

        XCTAssertEqual(completedPasses(), 1, "no second pass beside a drain; log: \(logged)")
        XCTAssertTrue(logged.contains { $0.contains("deferred to a background task") && $0.contains("an offload is in progress") },
                      "the deferral must say why; log: \(logged)")
        XCTAssertTrue(RescoreBackgroundScheduler.isRescoreOwed, "the deferred follow-up stays owed")
        XCTAssertFalse(engine.computing)
    }

    /// One trigger that carried `skipIfUnchanged` keeps the gate for the follow-up, so a duplicate offload
    /// that lands mid-pass cannot force a whole extra window.
    func testFollowUpKeepsSkipIfUnchangedWhenAllQueuedTriggersWereGated() {
        var allGated = IntelligenceEngine.followUpKeepsGate(alreadyQueued: false, allGatedSoFar: true, incoming: true)
        XCTAssertTrue(allGated)
        allGated = IntelligenceEngine.followUpKeepsGate(alreadyQueued: true, allGatedSoFar: allGated, incoming: true)
        XCTAssertTrue(allGated, "every queued trigger was gated")
    }

    /// An import, an edit or a heal changes scores without changing the HR fingerprint, so one ungated
    /// trigger makes the follow-up unconditional, and a later gated one cannot restore the gate.
    func testOneUngatedTriggerMakesTheFollowUpUnconditional() {
        var allGated = IntelligenceEngine.followUpKeepsGate(alreadyQueued: false, allGatedSoFar: true, incoming: true)
        allGated = IntelligenceEngine.followUpKeepsGate(alreadyQueued: true, allGatedSoFar: allGated, incoming: false)
        XCTAssertFalse(allGated)
        allGated = IntelligenceEngine.followUpKeepsGate(alreadyQueued: true, allGatedSoFar: allGated, incoming: true)
        XCTAssertFalse(allGated)
        // A fresh queue starts over regardless of the stale value left by the previous one.
        XCTAssertTrue(IntelligenceEngine.followUpKeepsGate(alreadyQueued: false, allGatedSoFar: false, incoming: true))
        XCTAssertFalse(IntelligenceEngine.followUpKeepsGate(alreadyQueued: false, allGatedSoFar: true, incoming: false))
    }
}
