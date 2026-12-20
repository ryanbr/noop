import XCTest
import Foundation
import WhoopProtocol
import WhoopStore
import StrandAnalytics
@testable import Strand

/// Drives the real scoring pass over a ring night that has heart rate and a bed window but no hypnogram,
/// then flips Settings > Sleep start and end both ways.
@MainActor
final class OuraSleepTimeSourceEngineTests: XCTestCase {
    private let canonical = "my-whoop"
    private let ring = "oura-TEST"

    func testSwitchingTheSourceMovesTheNightAndLeavesOneSession() async throws {
        let defaults = UserDefaults.standard
        let keys = [SleepTimeSource.storageKey, DayCycleMode.storageKey, "noop.analyzeWatermark",
                    "analyzeRecent.stepsMotionCache.v1", RescoreBackgroundScheduler.owedKey,
                    RescoreBackgroundScheduler.owedTokenKey, RescoreBackgroundScheduler.lastPassSecondsKey]
        let saved = keys.map { ($0, defaults.object(forKey: $0)) }
        defer {
            for (key, value) in saved {
                if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            }
        }
        for key in keys { defaults.removeObject(forKey: key) }

        // Yesterday's night: in bed at 23:30, awake at 90 bpm until 01:00, asleep in the fifties until 08:00.
        let calendar = Calendar.current
        let yesterday = try XCTUnwrap(calendar.date(byAdding: .day, value: -1, to: calendar.startOfDay(for: Date())))
        let midnight = Int(yesterday.timeIntervalSince1970)
        let bed = midnight - 1_800, asleep = midnight + 3_600, wake = midnight + 8 * 3_600
        let hr = stride(from: bed - 6 * 3_600, to: wake + 3_600, by: 5).map { t in
            HRSample(ts: t, bpm: t >= asleep && t < wake ? 56 + Int(sin(Double(t - asleep) / 900) * 2) : 90)
        }
        let window = WhoopEvent(ts: wake + 60, kind: OuraStreamMapping.bedWindowEventKind,
                                payload: ["start_ts": .int(bed), "end_ts": .int(wake)])

        let store = try await WhoopStore.inMemory()
        try DeviceRegistryStore(dbQueue: store.registryWriter).add(PairedDevice(
            id: ring, brand: "Oura", model: "Ring 3", sourceKind: .liveBLE, capabilities: [.hr, .hrv],
            status: .active, addedAt: 2, lastSeenAt: 2))
        _ = try await store.insert(Streams(hr: hr, events: [window]), deviceId: ring)
        let repo = Repository(deviceId: ring)
        repo.setStoreForTesting(store)
        let engine = IntelligenceEngine(repo: repo, profile: ProfileStore(), deviceId: canonical)
        func night() async throws -> CachedSleepSession {
            await engine.analyzeRecent(maxDays: 3, force: true)
            // Deleting the replaced night queues one follow-up pass. Let it end before the next switch, or
            // that switch is only queued behind it.
            var idle = 0
            for _ in 0..<400 where idle < 5 {
                try await Task.sleep(nanoseconds: 50_000_000)
                idle = engine.computing ? 0 : idle + 1
            }
            XCTAssertEqual(idle, 5, "the follow-up pass must end")
            let rows = try await store.sleepSessions(deviceId: canonical + "-noop", from: bed - 7_200,
                                                     to: wake + 7_200, limit: 50)
            XCTAssertEqual(rows.count, 1, "the replaced night must not stay beside the new one")
            return try XCTUnwrap(rows.first)
        }

        let byRing = try await night()
        XCTAssertEqual([byRing.startTs, byRing.endTs], [bed, wake], "the ring is the default")

        defaults.set(SleepTimeSource.noop.rawValue, forKey: SleepTimeSource.storageKey)
        let byNoop = try await night()
        XCTAssertGreaterThan(byNoop.startTs, bed + 3_600, "NOOP starts the night where heart rate drops")

        defaults.set(SleepTimeSource.ring.rawValue, forKey: SleepTimeSource.storageKey)
        let back = try await night()
        XCTAssertEqual([back.startTs, back.endTs], [bed, wake])
    }
}
