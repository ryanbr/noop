import XCTest
import GRDB
@testable import WhoopStore

/// The `ownerTagged` figure of `dayStreamFingerprint` answers "has this device ever banked a tagged WHOOP 5 beat".
/// On a WHOOP 4.0, which has none, the `(deviceId, ts)` index made that answer a walk of every beat the device
/// owns, on every night of every re-score. These tests pin the value per device and the index the check seeks.
final class OwnerTaggedRRQueryTests: XCTestCase {

    func testOwnerTaggedBitPerDevice() async throws {
        let store = try await WhoopStore.inMemory()
        let base = 1_790_000_000
        try await store.seedOwnerTaggedRowsInTest(base: base)
        let expected = ["a": 0, "b": 1, "c": 0]
        for (device, bit) in expected {
            let fp = try await store.dayStreamFingerprint(deviceId: device, from: base - 3600, to: base + 3600)
            XCTAssertTrue(fp.contains("|ownerTagged\(bit)|"), "\(device): \(fp)")
        }
    }

    func testOwnerTaggedQuerySeeksTheSourceIndex() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedOwnerTaggedRowsInTest(base: 1_790_000_000)
        let details = try await store.ownerTaggedPlanInTest()
        XCTAssertTrue(details.contains { $0.contains("rrInterval_source_suspect") }, "\(details)")
    }
}

extension WhoopStore {
    /// Device `a` has only SpO2-IBI (channel 2) beats, `b` one tagged channel-5 beat, `c` no beats at all.
    func seedOwnerTaggedRowsInTest(base: Int) throws {
        try syncWrite { db in
            for i in 0..<20 {
                try db.execute(sql: """
                    INSERT INTO rrInterval (deviceId, ts, rrMs, seq, ord, srcChannel) VALUES ('a', ?, 800, 0, 0, 2)
                    """, arguments: [base + i])
            }
            try db.execute(sql: """
                INSERT INTO rrInterval (deviceId, ts, rrMs, seq, ord, srcChannel) VALUES ('b', ?, 800, 0, 0, 5)
                """, arguments: [base])
        }
    }

    /// The `detail` column of the shipped sub-select's query plan.
    func ownerTaggedPlanInTest() throws -> [String] {
        try syncRead { db in
            try Row.fetchAll(db, sql: "EXPLAIN QUERY PLAN SELECT " + WhoopStore.ownerTaggedRRSubselect,
                             arguments: ["d": "a"]).map { $0["detail"] as String }
        }
    }
}
