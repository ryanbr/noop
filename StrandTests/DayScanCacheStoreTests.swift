import XCTest
import Foundation
import WhoopProtocol
import WhoopStore
import StrandAnalytics
@testable import Strand

/// #1538. The on-disk day-scan cache: what it trusts, what it throws away, and that a pass served from it
/// stores the same rows as one scored cold.
@MainActor
final class DayScanCacheStoreTests: XCTestCase {

    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("dayscan-tests-\(UUID().uuidString)", isDirectory: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: Fixtures

    private func entry(day: String, seed: Int = 1) -> IntelligenceEngine.CachedDayScan {
        let stages = [StageSegment(start: 100, end: 200, stage: "light")]
        let session = SleepSession(start: 100, end: 200, efficiency: 0.9, stages: stages,
                                   restingHR: 50 + seed, avgHRV: 60.5)
        let daily = DailyMetric(day: day, totalSleepMin: 400, efficiency: 0.9, deepMin: 80, remMin: 90,
                                lightMin: 230, disturbances: 2, restingHr: 50 + seed, avgHrv: 60.5,
                                recovery: 70, strain: 10, exerciseCount: 0)
        let result = AnalyticsEngine.DayResult(daily: daily, sleepSessions: [session], cachedSleep: [],
                                               workouts: [], recovery: 70, strain: 10,
                                               nightlySkinTempC: 33.25 + Double(seed))
        let scan = IntelligenceEngine.DayScan(
            result: result, rhrLine: "rhr line", rhrBinLine: nil, respLine: nil, readOwner: "my-whoop",
            hrRows: 1_000 + seed, sleepTrace: ["trace a"], stepsTrace: [], hrvTrace: [], hrvDiag: "diag",
            spo2Candidate: nil, hrvOverCounted: false, primarySessionRHR: 51.5,
            primarySessionRHRCoverage: PrimarySessionRestingHR.Coverage(validSamples: 900, durationSec: 28_800))
        return IntelligenceEngine.CachedDayScan(key: "my-whoop|\(seed):\(seed)::s|streams-\(day)", scan: scan)
    }

    private func store(id: String = "A") -> DayScanCacheStore {
        DayScanCacheStore(directory: directory, executableID: id)
    }

    private func files() -> [String] {
        ((try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []).sorted()
    }

    // MARK: Store

    func testRoundTrip() {
        let s = store()
        let days = ["2026-11-25", "2026-11-26", "2026-11-27"]
        for (i, d) in days.enumerated() { s.save(day: d, entry: entry(day: d, seed: i + 1), configSig: "sig") }
        s.flush()
        let loaded = store().load(configSig: "sig")
        XCTAssertEqual(Set(loaded.keys), Set(days))
        for (i, d) in days.enumerated() {
            let want = entry(day: d, seed: i + 1)
            XCTAssertEqual(loaded[d]?.key, want.key)
            XCTAssertEqual(loaded[d]?.scan.result, want.scan.result)
            XCTAssertEqual(loaded[d]?.scan.hrRows, want.scan.hrRows)
            XCTAssertEqual(loaded[d]?.scan.sleepTrace, want.scan.sleepTrace)
            XCTAssertEqual(loaded[d]?.scan.primarySessionRHRCoverage, want.scan.primarySessionRHRCoverage)
        }
    }

    func testDifferentExecutableUUIDDiscardsCache() {
        store(id: "A").save(day: "2026-11-27", entry: entry(day: "2026-11-27"), configSig: "sig")
        store(id: "A").flush()
        XCTAssertEqual(files(), ["2026-11-27.plist"])
        XCTAssertTrue(store(id: "B").load(configSig: "sig").isEmpty,
                      "a scan scored by another build must never be served")
        XCTAssertEqual(files(), [], "the stale file is deleted, not just skipped")
    }

    func testConfigSigChangeDiscardsCache() {
        let s = store()
        s.save(day: "2026-11-27", entry: entry(day: "2026-11-27"), configSig: "old")
        s.flush()
        XCTAssertTrue(s.load(configSig: "new").isEmpty)
        XCTAssertEqual(files(), [])
    }

    func testCorruptFileIsAMiss() throws {
        let s = store()
        s.save(day: "2026-11-26", entry: entry(day: "2026-11-26"), configSig: "sig")
        s.save(day: "2026-11-27", entry: entry(day: "2026-11-27", seed: 2), configSig: "sig")
        s.flush()
        try Data("not a plist".utf8).write(to: directory.appendingPathComponent("2026-11-26.plist"))
        let loaded = s.load(configSig: "sig")
        XCTAssertEqual(Set(loaded.keys), ["2026-11-27"], "the other night still loads")
        XCTAssertEqual(files(), ["2026-11-27.plist"], "the corrupt file is removed")
    }

    func testPruneDropsNightsOutsideWindow() {
        let s = store()
        for d in ["2026-11-01", "2026-11-26", "2026-11-27"] {
            s.save(day: d, entry: entry(day: d), configSig: "sig")
        }
        s.prune(keeping: ["2026-11-26", "2026-11-27"])
        s.flush()
        XCTAssertEqual(files(), ["2026-11-26.plist", "2026-11-27.plist"])
    }

    func testExecutableIDIsStableAndReadFromTheBinary() {
        let id = DayScanCacheStore.currentExecutableID()
        XCTAssertEqual(id, DayScanCacheStore.currentExecutableID())
        XCTAssertFalse(id.hasPrefix("bundle:"), "an LC_UUID must be readable in a normal process: \(id)")
        XCTAssertNotNil(UUID(uuidString: String(id.split(separator: "+")[0])))
    }

    func testDayPersistsOnlyWithAtLeastTwoGravityRows() {
        XCTAssertFalse(DayScanCacheStore.persistsDay(gravityRows: 0))
        XCTAssertFalse(DayScanCacheStore.persistsDay(gravityRows: 1))
        XCTAssertTrue(DayScanCacheStore.persistsDay(gravityRows: 2))
    }

    // MARK: Engine

    private let canonical = "my-whoop"
    private let active = "new-five"

    private func withCleanDefaults(_ body: () async throws -> Void) async throws {
        let defaults = UserDefaults.standard
        let keys = [
            "profile.dateOfBirth", "profile.age", "profile.sex", "profile.weightKg",
            "profile.heightCm", "profile.waistCm", "profile.hrMaxOverride", "profile.stepTicksPerStep",
            "profile.stepsCalibrationCoefficient", "profile.stepsCalibrationSampleDays",
            "profile.stepsCalibrationConfidence", "profile.stepsCalibrationManual",
            "profile.stepsManualCoefficient", "profile.stepsHasBankedMotion",
            "noop.analyzeWatermark", "analyzeRecent.stepsMotionCache.v1",
            "noop.hrvBaselineEpoch", "noop.recoveryBaselineEpoch", UnitPrefs.hrvWindowKey,
            RescoreBackgroundScheduler.owedKey, RescoreBackgroundScheduler.owedTokenKey,
            RescoreBackgroundScheduler.lastPassSecondsKey, DayCycleMode.storageKey,
            PuffinExperiment.experimentalSleepV2Key, PuffinExperiment.motionAwareWakeKey,
        ]
        let saved = keys.map { ($0, defaults.object(forKey: $0)) }
        defer {
            for (key, value) in saved {
                if let value { defaults.set(value, forKey: key) } else { defaults.removeObject(forKey: key) }
            }
        }
        for key in keys { defaults.removeObject(forKey: key) }
        defaults.set(DayCycleMode.midnight.rawValue, forKey: DayCycleMode.storageKey)
        defaults.set(true, forKey: PuffinExperiment.experimentalSleepV2Key)
        defaults.set(false, forKey: PuffinExperiment.motionAwareWakeKey)
        try await body()
    }

    /// One night of HR and R-R from yesterday's midnight, the last 8 hours asleep, with or without gravity.
    private func night(withGravity: Bool) -> Streams {
        let start = Int(Calendar.current.startOfDay(for: Date()).timeIntervalSince1970) - 86_400
        var hr: [HRSample] = [], rr: [RRInterval] = [], gravity: [GravitySample] = []
        for i in 0..<(24 * 3_600) {
            let asleep = i >= 16 * 3_600
            let phase = asleep ? i - 16 * 3_600 : i
            let bpm = asleep ? 64 + Int(sin(Double(phase) / 900) * 5) : 74 + Int(sin(Double(phase) / 500) * 11)
            let ts = start - 16 * 3_600 + i
            hr.append(HRSample(ts: ts, bpm: bpm))
            rr.append(RRInterval(ts: ts, rrMs: 900 + (i.isMultiple(of: 2) ? 16 : -16)))
            if withGravity && i.isMultiple(of: 30) {
                let wobble = asleep ? 0 : 0.3 * sin(Double(i) / 120)
                gravity.append(GravitySample(ts: ts, x: wobble, y: 0, z: 1 - abs(wobble) / 4, dynAccel: nil))
            }
        }
        return Streams(hr: hr, rr: rr, gravity: gravity)
    }

    private func makeEngine(store: WhoopStore, scanStore: DayScanCacheStore?,
                            log: @escaping (String) -> Void) throws -> IntelligenceEngine {
        let repo = Repository(deviceId: canonical)
        repo.setStoreForTesting(store)
        repo.adoptActiveDeviceId(active)
        let engine = IntelligenceEngine(repo: repo, profile: ProfileStore(), deviceId: canonical)
        engine.dayScanStore = scanStore
        engine.diagnosticSink = { line, _ in log(line) }
        return engine
    }

    private func seed(_ store: WhoopStore, withGravity: Bool) async throws {
        let registry = DeviceRegistryStore(dbQueue: store.registryWriter)
        try registry.add(PairedDevice(id: canonical, brand: "WHOOP", model: "WHOOP", sourceKind: .liveBLE,
            capabilities: [.hr, .hrv], status: .paired, addedAt: 1, lastSeenAt: 1))
        try registry.add(PairedDevice(id: active, brand: "WHOOP", model: "5.0", sourceKind: .liveBLE,
            capabilities: [.hr, .hrv], status: .active, addedAt: 2, lastSeenAt: 2))
        _ = try await store.insert(night(withGravity: withGravity), deviceId: canonical)
    }

    private struct Rows: Equatable {
        var daily: [DailyMetric]
        var sleep: [CachedSleepSession]
        var series: [String: [MetricPoint]]
    }

    private func rows(_ store: WhoopStore) async throws -> Rows {
        let computed = canonical + "-noop"
        let daily = try await store.dailyMetrics(deviceId: computed, from: "2000-01-01", to: "2999-12-31")
        let sleep = try await store.sleepSessions(deviceId: computed, from: 0, to: Int.max / 2, limit: 1_000)
        var series: [String: [MetricPoint]] = [:]
        for key in try await store.metricKeys(deviceId: computed).sorted() {
            series[key] = try await store.metricSeries(deviceId: computed, key: key,
                                                       from: "2000-01-01", to: "2999-12-31")
        }
        return Rows(daily: daily, sleep: sleep, series: series)
    }

    func testWarmPassMatchesColdPass() async throws {
        try await withCleanDefaults {
            let store = try await WhoopStore.inMemory()
            try await seed(store, withGravity: true)
            let scanStore = DayScanCacheStore(directory: directory, executableID: "test-build")

            // Two passes on the first engine: the first banks sleep sessions, which move the habitual-sleep
            // inputs to the config signature; the second is the settled cold reference.
            var coldLog: [String] = []
            let cold = try makeEngine(store: store, scanStore: scanStore) { coldLog.append($0) }
            await cold.analyzeRecent(maxDays: 2, force: true)
            await cold.analyzeRecent(maxDays: 2, force: true)
            scanStore.flush()
            XCTAssertFalse(files().isEmpty, "scored nights should reach the disk: \(coldLog)")
            let coldRows = try await rows(store)
            XCTAssertFalse(coldRows.daily.isEmpty)

            // A new engine is a new process as far as the in-memory cache is concerned.
            var warmLog: [String] = []
            let warm = try makeEngine(store: store, scanStore: scanStore) { warmLog.append($0) }
            await warm.analyzeRecent(maxDays: 2, force: true)
            XCTAssertTrue(warmLog.contains { $0.contains("dayCache reused=2/2") && $0.contains("restored=") },
                          "every night should come from the disk copy: \(warmLog)")
            let warmRows = try await rows(store)
            XCTAssertEqual(warmRows, coldRows, "a pass served from the disk cache must store what a cold pass stored")

            // And against a pass that has no disk cache at all, on a fresh engine.
            var bareLog: [String] = []
            let bare = try makeEngine(store: store, scanStore: nil) { bareLog.append($0) }
            await bare.analyzeRecent(maxDays: 2, force: true)
            XCTAssertTrue(bareLog.contains { $0.contains("dayCache reused=0/2") }, "\(bareLog)")
            let bareRows = try await rows(store)
            XCTAssertEqual(bareRows, warmRows)
        }
    }

    func testNoGravityDayIsNeverPersisted() async throws {
        try await withCleanDefaults {
            let store = try await WhoopStore.inMemory()
            try await seed(store, withGravity: false)
            let scanStore = DayScanCacheStore(directory: directory, executableID: "test-build")
            var log: [String] = []
            let engine = try makeEngine(store: store, scanStore: scanStore) { log.append($0) }
            await engine.analyzeRecent(maxDays: 2, force: true)
            await engine.analyzeRecent(maxDays: 2, force: true)
            scanStore.flush()
            XCTAssertEqual(files(), [], "a day that may have read stored sleep sessions must not outlive the process")
            XCTAssertTrue(log.contains { $0.contains("dayCache") && $0.contains("notPersisted(noGravity):") },
                          "the skip is reported: \(log)")
            XCTAssertTrue(log.contains { $0.contains("dayCache reused=2/2") },
                          "in memory it is still reused within the process: \(log)")
        }
    }
}
