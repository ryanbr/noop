import XCTest
import WhoopProtocol
import WhoopStore
@testable import Strand

/// Pins that the #547 timestamp heal does not start in a background wake. The heal can trigger a full-history
/// rescore, which a backgrounded process cannot afford under the iOS CPU limit, so it waits for the
/// foreground the same way `runHistoryRepairIfNeeded` does, leaving both flags as they were so it still runs.
final class TimestampHealBackgroundGuardTests: XCTestCase {

    @MainActor
    func testBackgroundedHealNeitherPurgesNorSetsFlags() async throws {
        let defaults = UserDefaults.standard
        let keys = [IntelligenceEngine.timestampHealFlagKey, IntelligenceEngine.timestampHealPendingKey,
                    "noop.analyzeWatermark", RescoreBackgroundScheduler.owedKey,
                    RescoreBackgroundScheduler.owedTokenKey, RescoreBackgroundScheduler.lastPassSecondsKey,
                    RescoreBackgroundScheduler.lastAttemptStartedAtKey,
                    RescoreBackgroundScheduler.owedAfterCompletedPassKey]
        let saved = keys.map { ($0, defaults.object(forKey: $0)) }
        let savedProvider = RescoreBackgroundScheduler.offloadActive
        let savedProbe = RescoreBackgroundScheduler.cpuProbe
        let savedRestSleep = RescoreBackgroundScheduler.restSleep
        defer {
            for (key, value) in saved {
                if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            }
            RescoreBackgroundScheduler.offloadActive = savedProvider
            RescoreBackgroundScheduler.isBackgroundedOverride = nil
            RescoreBackgroundScheduler.cpuProbe = savedProbe
            RescoreBackgroundScheduler.restSleep = savedRestSleep
            RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        }
        for key in keys { defaults.removeObject(forKey: key) }
        // Without the guard the heal starts a backgrounded rescore, which paces by process CPU; stub the
        // probe and the rest so a red run fails on the assertions rather than sleeping for real.
        RescoreBackgroundScheduler.resetCPUSamplesForTesting()
        RescoreBackgroundScheduler.cpuProbe = { 0 }
        RescoreBackgroundScheduler.restSleep = { _ in }
        RescoreBackgroundScheduler.offloadActive = { false }
        IntelligenceEngine.requestTimestampReheal()

        let store = try await WhoopStore.inMemory()
        let farPast = 1_250_000_000   // below MIN_PLAUSIBLE_UNIX, so the heal would purge it
        _ = try await store.insert(Streams(hr: [HRSample(ts: farPast, bpm: 60)]), deviceId: "test")
        let repo = Repository(deviceId: "test")
        repo.setStoreForTesting(store)
        let engine = IntelligenceEngine(repo: repo, profile: ProfileStore(), deviceId: "test")

        RescoreBackgroundScheduler.isBackgroundedOverride = true
        await engine.runTimestampHealIfNeeded(historyDays: 2)

        let rows = try await store.hrSamples(deviceId: "test", from: 0, to: Int.max, limit: 10)
        XCTAssertEqual(rows.map(\.ts), [farPast], "a backgrounded heal must not purge")
        XCTAssertNil(defaults.object(forKey: IntelligenceEngine.timestampHealFlagKey),
                     "the done flag stays unset so the heal still runs in the foreground")
        XCTAssertTrue(defaults.bool(forKey: IntelligenceEngine.timestampHealPendingKey),
                      "the pending re-heal request survives the background wake")
    }
}
