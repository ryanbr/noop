import XCTest
import GRDB
import WhoopProtocol
@testable import WhoopStore

/// #2945: the WHOOP 4.0 frame-92 counter is stored raw in its own table, never in `stepSample`.
final class StepCounterRawSampleTests: XCTestCase {

    private func rows(_ store: WhoopStore, _ deviceId: String) async throws -> [StepCounterRawSample] {
        try await store.dbWriter.read { db in
            try Row.fetchAll(db, sql: "SELECT ts, raw FROM stepCounterRawSample WHERE deviceId = ? ORDER BY ts",
                             arguments: [deviceId])
                .map { StepCounterRawSample(ts: $0["ts"], raw: $0["raw"]) }
        }
    }

    func testStoresRawCounterAndKeepsItOutOfStepSample() async throws {
        let store = try await WhoopStore.inMemory()
        let samples = [StepCounterRawSample(ts: 100, raw: 3153), StepCounterRawSample(ts: 101, raw: 4_000_000_000)]
        _ = try await store.insert(Streams(stepCounterRaw: samples), deviceId: "dev1")
        // Re-banking the same seconds is a no-op (strap re-offload), not a duplicate.
        _ = try await store.insert(Streams(stepCounterRaw: samples), deviceId: "dev1")
        let got = try await rows(store, "dev1")
        XCTAssertEqual(got, samples)   // full u32 range survives
        let stepRows = try await store.dbWriter.read { db in
            try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM stepSample") ?? -1
        }
        XCTAssertEqual(stepRows, 0, "the 4.0 counter must never reach the steps table")
    }

    func testFlagOffStoresNothing() async throws {
        let store = try await WhoopStore.inMemory()
        WhoopStore.recordStepCounterRaw = false
        defer { WhoopStore.recordStepCounterRaw = true }
        _ = try await store.insert(Streams(stepCounterRaw: [StepCounterRawSample(ts: 1, raw: 1)]), deviceId: "dev1")
        let got = try await rows(store, "dev1")
        XCTAssertTrue(got.isEmpty)
    }
}
