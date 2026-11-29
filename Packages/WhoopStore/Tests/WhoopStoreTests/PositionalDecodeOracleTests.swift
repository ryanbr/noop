import XCTest
import GRDB
import WhoopProtocol
@testable import WhoopStore

/// The per-night stream readers decode their rows by column position. Each test here compares them, on
/// seeded stores, against a reference that decodes the same query by column name, and checks the full
/// arrays, so the positional decode cannot change a value, an optional, or the row order.
final class PositionalDecodeOracleTests: XCTestCase {

    private let base = 1_790_000_000

    /// A window inside the seeded rows, one overlapping their start, one overlapping their end, and one
    /// outside them, plus a LIMIT that cuts the inside window short.
    private var windows: [(from: Int, to: Int, limit: Int)] {
        [(base, base + 7_200, 100_000),
         (base - 600, base + 30, 100_000),
         (base + 7_100, base + 9_000, 100_000),
         (base + 20_000, base + 21_000, 100_000),
         (base, base + 7_200, 7)]
    }

    func testHROracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.hrSamples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedHRInTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.hrSamples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        // PPG-only seconds are present, and the REAL PPG bpm reads back rounded.
        XCTAssertTrue(inside.contains(HRSample(ts: base + 1, bpm: 72)), "\(inside.prefix(4))")
        XCTAssertFalse(inside.isEmpty)
    }

    func testGravityOracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.gravitySamples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedGravityInTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.gravitySamples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        XCTAssertTrue(inside.contains { $0.dynAccel == nil })
        XCTAssertTrue(inside.contains { $0.dynAccel != nil })
    }

    func testSkinTempOracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.skinTempSamples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedSkinTempInTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.skinTempSamples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        XCTAssertTrue(inside.contains { $0.aux1Raw == nil && $0.aux2Raw == nil })
        XCTAssertTrue(inside.contains { $0.aux1Raw != nil && $0.aux2Raw == nil })
        XCTAssertTrue(inside.contains { $0.aux1Raw != nil && $0.aux2Raw != nil })
    }

    func testStepOracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.stepSamples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedStepInTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.stepSamples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        XCTAssertTrue(inside.contains { $0.activityClass == nil })
        XCTAssertTrue(inside.contains { $0.activityClass != nil })
    }

    func testSpO2Oracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.spo2Samples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedSpO2InTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.spo2Samples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        XCTAssertFalse(inside.isEmpty)
    }

    func testRespOracle() async throws {
        let store = try await WhoopStore.inMemory()
        try await store.seedPositionalStreamsInTest(base: base)
        for w in windows {
            let got = try await store.respSamples(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            let want = try await store.nameDecodedRespInTest(deviceId: "d", from: w.from, to: w.to, limit: w.limit)
            XCTAssertEqual(got, want, "\(w)")
        }
        let inside = try await store.respSamples(deviceId: "d", from: base, to: base + 7_200, limit: 100_000)
        XCTAssertFalse(inside.isEmpty)
    }

    /// One store per SQL branch of `rrIntervals`: a WHOOP 5 (tagged rows), a WHOOP 4 (channel-8 history),
    /// and an Oura ring (the fallback branch). Every branch returns both nil and non-nil `ord`; the WHOOP 4
    /// and Oura branches also return both nil and non-nil `srcChannel`, while the WHOOP 5 branch pins one
    /// channel and never returns a nil source.
    func testRROracleAllBranches() async throws {
        for branch in ["w5", "w4", "oura"] {
            let store = try await WhoopStore.inMemory()
            try await store.seedPositionalRRInTest(branch: branch, base: base)
            for w in windows {
                let got = try await store.rrIntervals(deviceId: branch, from: w.from, to: w.to, limit: w.limit)
                let want = try await store.nameDecodedRRInTest(deviceId: branch, from: w.from, to: w.to, limit: w.limit)
                XCTAssertEqual(got, want, "\(branch) \(w)")
            }
            let inside = try await store.rrIntervals(deviceId: branch, from: base, to: base + 7_200, limit: 100_000)
            XCTAssertTrue(inside.contains { $0.ord == nil }, branch)
            XCTAssertTrue(inside.contains { $0.ord != nil }, branch)
            if branch == "w5" {
                XCTAssertTrue(inside.allSatisfy { $0.srcChannel == .whoop5Historical }, branch)
            } else {
                XCTAssertTrue(inside.contains { $0.srcChannel == nil }, branch)
                XCTAssertTrue(inside.contains { $0.srcChannel != nil }, branch)
            }
        }
    }
}

extension WhoopStore {
    /// Two hours of per-second rows for device `d`. HR has measured seconds and PPG-only seconds (odd
    /// seconds in the first ten minutes carry PPG only, with a REAL bpm of 71.5); every optional column
    /// alternates between nil and a value.
    func seedPositionalStreamsInTest(base: Int) throws {
        try syncWrite { db in
            for i in stride(from: 0, through: 7_200, by: 1) {
                let ts = base + i
                let ppgOnly = i < 600 && i % 2 == 1
                if !ppgOnly {
                    try db.execute(sql: "INSERT INTO hrSample (deviceId, ts, bpm) VALUES ('d', ?, ?)",
                                   arguments: [ts, 50 + i % 40])
                }
                if i < 900 {
                    // Measured seconds also carry a PPG estimate; the measured value must win there.
                    try db.execute(sql: "INSERT INTO ppgHrSample (deviceId, ts, bpm, conf) VALUES ('d', ?, ?, 0.9)",
                                   arguments: [ts, ppgOnly ? 71.5 : 99.4])
                }
                guard i % 3 == 0 else { continue }
                try db.execute(sql: "INSERT INTO gravitySample (deviceId, ts, x, y, z, dynAccel) VALUES ('d', ?, ?, ?, ?, ?)",
                               arguments: [ts, 0.01 * Double(i % 7), -0.5, 0.98,
                                           i % 2 == 0 ? nil : 0.125 * Double(i % 5)])
                try db.execute(sql: "INSERT INTO skinTempSample (deviceId, ts, raw, aux1Raw, aux2Raw) VALUES ('d', ?, ?, ?, ?)",
                               arguments: [ts, 3_000 + i % 11,
                                           i % 2 == 0 ? nil : i % 13,
                                           i % 4 == 3 ? i % 17 : nil])
                try db.execute(sql: "INSERT INTO stepSample (deviceId, ts, counter, activityClass) VALUES ('d', ?, ?, ?)",
                               arguments: [ts, i / 3, i % 2 == 0 ? nil : i % 4])
                try db.execute(sql: "INSERT INTO spo2Sample (deviceId, ts, red, ir) VALUES ('d', ?, ?, ?)",
                               arguments: [ts, 40_000 + i % 9, 50_000 + i % 5])
                try db.execute(sql: "INSERT INTO respSample (deviceId, ts, raw) VALUES ('d', ?, ?)",
                               arguments: [ts, 1_000 + i % 19])
            }
        }
    }

    /// Beats for one `rrIntervals` branch, under a device id equal to the branch name.
    func seedPositionalRRInTest(branch: String, base: Int) throws {
        try syncWrite { db in
            func beat(_ ts: Int, _ rr: Int, _ src: Int?, _ ord: Int?, seq: Int = 0, suspect: Int? = nil) throws {
                try db.execute(sql: """
                    INSERT INTO rrInterval (deviceId, ts, rrMs, seq, ord, srcChannel, tsSuspect)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, arguments: [branch, ts, rr, seq, ord, src, suspect])
            }
            for i in stride(from: 0, through: 7_200, by: 2) {
                let ts = base + i
                let ord: Int? = i % 4 == 0 ? nil : i % 3
                switch branch {
                case "w5":
                    try beat(ts, 800 + i % 50, 5, ord)
                    try beat(ts, 810 + i % 50, 7, ord)
                    try beat(ts, 820, nil, nil, seq: 3)
                case "w4":
                    // First hour: labelled type-47 history; second hour: legacy unlabelled rows only.
                    if i < 3_600 {
                        try beat(ts, 900 + i % 30, 8, ord)
                        try beat(ts, 905, 10, nil, seq: 3)
                    } else {
                        try beat(ts, 910 + i % 30, nil, ord)
                    }
                default:
                    // Green beats win the first hour, the amplitude family the second; NULL rows pass.
                    try beat(ts, 700 + i % 60, i < 3_600 ? 1 : 3, ord)
                    if i % 6 == 0 { try beat(ts, 720, 2, nil, seq: 3) }
                    if i % 10 == 0 { try beat(ts, 730 + i % 7, nil, ord, seq: 1) }
                }
                if i % 100 == 0 { try beat(ts, 333, branch == "w5" ? 5 : nil, nil, seq: 2, suspect: 1) }
            }
        }
    }

    // MARK: Reference implementations: the same queries, decoded by column name

    func nameDecodedHRInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [HRSample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, bpm FROM (
                    SELECT ts, bpm FROM hrSample
                    WHERE deviceId = ? AND ts >= ? AND ts <= ?
                    UNION ALL
                    SELECT p.ts, CAST(ROUND(p.bpm) AS INTEGER) AS bpm FROM ppgHrSample p
                    WHERE p.deviceId = ? AND p.ts >= ? AND p.ts <= ?
                      AND NOT EXISTS (
                        SELECT 1 FROM hrSample h
                        WHERE h.deviceId = p.deviceId AND h.ts = p.ts)
                )
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to,
                                 deviceId, from, to,
                                 limit])
                .map { HRSample(ts: $0["ts"], bpm: $0["bpm"]) }
        }
    }

    func nameDecodedSpO2InTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [SpO2Sample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, red, ir FROM spo2Sample
                WHERE deviceId = ? AND ts >= ? AND ts <= ?
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to, limit])
                .map { SpO2Sample(ts: $0["ts"], red: $0["red"], ir: $0["ir"]) }
        }
    }

    func nameDecodedSkinTempInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [SkinTempSample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, raw, aux1Raw, aux2Raw FROM skinTempSample
                WHERE deviceId = ? AND ts >= ? AND ts <= ?
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to, limit])
                .map { SkinTempSample(ts: $0["ts"], raw: $0["raw"],
                                      aux1Raw: $0["aux1Raw"], aux2Raw: $0["aux2Raw"]) }
        }
    }

    func nameDecodedStepInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [StepSample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, counter, activityClass FROM stepSample
                WHERE deviceId = ? AND ts >= ? AND ts <= ?
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to, limit])
                .map { StepSample(ts: $0["ts"], counter: $0["counter"], activityClass: $0["activityClass"]) }
        }
    }

    func nameDecodedRespInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [RespSample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, raw FROM respSample
                WHERE deviceId = ? AND ts >= ? AND ts <= ?
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to, limit])
                .map { RespSample(ts: $0["ts"], raw: $0["raw"]) }
        }
    }

    func nameDecodedGravityInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [GravitySample] {
        try syncRead { db in
            try Row.fetchAll(db, sql: """
                SELECT ts, x, y, z, dynAccel FROM gravitySample
                WHERE deviceId = ? AND ts >= ? AND ts <= ?
                ORDER BY ts ASC LIMIT ?
                """, arguments: [deviceId, from, to, limit])
                .map { GravitySample(ts: $0["ts"], x: $0["x"], y: $0["y"], z: $0["z"],
                                     dynAccel: $0["dynAccel"]) }
        }
    }

    /// Reference copy of `rrIntervals(deviceId:from:to:limit:unlabelledAliasOfWhoop5:)` with the alias flag
    /// false, decoding columns by name.
    func nameDecodedRRInTest(deviceId: String, from: Int, to: Int, limit: Int) throws -> [RRInterval] {
        try syncRead { db in
            let strictWhoop5 = try Self.isWhoop5RRSource(db: db, deviceId: deviceId,
                unlabelledAliasOfWhoop5: false)
            let strictWhoop4History: Bool
            if strictWhoop5 { strictWhoop4History = false }
            else {
                if try Self.isWhoop4RRSource(db: db, deviceId: deviceId) { strictWhoop4History = true }
                else {
                    strictWhoop4History = try Bool.fetchOne(db,
                        sql: "SELECT EXISTS(SELECT 1 FROM rrInterval WHERE deviceId = ? AND srcChannel = ?)",
                        arguments: [deviceId, RRSourceChannel.whoop4Historical.rawValue]) ?? false
                }
            }
            let whoop5SourcePredicate = """
                srcChannel = (SELECT MIN(srcChannel) FROM rrInterval
                    WHERE deviceId = :d AND ts >= :f AND ts <= :t AND srcChannel IN \(Self.scorableWhoop5Channels)
                    AND (tsSuspect IS NULL OR tsSuspect <> 1))
                """
            let sql: String
            if strictWhoop4History {
                sql = """
                    WITH whoop4HourChoice AS MATERIALIZED (
                        SELECT ts / 3600 AS hour,
                               MIN(CASE WHEN srcChannel = :whoop4Historical THEN 1
                                        WHEN srcChannel = :whoop4Realtime THEN 2
                                        WHEN srcChannel = :whoop4Standard THEN 3
                                        WHEN srcChannel IS NULL THEN 4 END) AS sourceChoice
                        FROM rrInterval
                        WHERE deviceId = :d
                          AND ts >= (:f / 3600) * 3600
                          AND ts < ((:t / 3600) + 1) * 3600
                          AND (tsSuspect IS NULL OR tsSuspect <> 1)
                          AND (srcChannel IS NULL OR srcChannel IN
                               (:whoop4Historical, :whoop4Realtime, :whoop4Standard))
                        GROUP BY ts / 3600
                    )
                    SELECT r.ts, r.rrMs, r.srcChannel, r.ord, r.seq FROM rrInterval r
                    JOIN whoop4HourChoice h ON h.hour = r.ts / 3600
                    WHERE r.deviceId = :d AND r.ts >= :f AND r.ts <= :t
                      AND (r.srcChannel IS NULL OR r.srcChannel <> :rrx)
                      AND ((r.srcChannel = :whoop4Historical AND h.sourceChoice = 1)
                           OR (r.srcChannel = :whoop4Realtime AND h.sourceChoice = 2)
                           OR (r.srcChannel = :whoop4Standard AND h.sourceChoice = 3)
                           OR (r.srcChannel IS NULL AND h.sourceChoice = 4))
                      AND (r.tsSuspect IS NULL OR r.tsSuspect <> 1)
                    ORDER BY r.ts ASC, r.ord ASC, r.rrMs ASC, r.seq ASC LIMIT :lim
                    """
            } else if strictWhoop5 {
                sql = """
                    SELECT ts, rrMs, srcChannel, ord, seq FROM rrInterval
                    WHERE deviceId = :d AND ts >= :f AND ts <= :t
                    AND (srcChannel IS NULL OR srcChannel <> :rrx)
                    AND \(whoop5SourcePredicate)
                    AND (tsSuspect IS NULL OR tsSuspect <> 1)
                    ORDER BY ts ASC, ord ASC, rrMs ASC, seq ASC LIMIT :lim
                    """
            } else {
                sql = """
                    WITH ouraHourChoice AS MATERIALIZED (
                        SELECT ts / 3600 AS hour, SUM(srcChannel = 1) > SUM(srcChannel <> 1) AS keepGreen
                        FROM rrInterval
                        WHERE deviceId = :d AND ts >= :f AND ts <= :t AND srcChannel IN \(Self.scorableOuraChannels)
                          AND (tsSuspect IS NULL OR tsSuspect <> 1)
                        GROUP BY ts / 3600
                    )
                    SELECT ts, rrMs, srcChannel, ord, seq FROM rrInterval
                    LEFT JOIN ouraHourChoice h ON h.hour = rrInterval.ts / 3600
                    WHERE deviceId = :d AND ts >= :f AND ts <= :t
                    AND (srcChannel IS NULL OR srcChannel <> :rrx)
                    AND (srcChannel IS NULL OR srcChannel NOT IN \(Self.scorableOuraChannels)
                         OR (srcChannel = 1) = h.keepGreen)
                    AND (tsSuspect IS NULL OR tsSuspect <> 1)
                    ORDER BY ts ASC, ord ASC, rrMs ASC, seq ASC LIMIT :lim
                    """
            }
            let rows = try Row.fetchAll(db, sql: sql,
                                        arguments: ["d": deviceId, "f": from, "t": to,
                                                    "rrx": RRSourceChannel.spo2Ibi.rawValue,
                                                    "whoop4Historical": RRSourceChannel.whoop4Historical.rawValue,
                                                    "whoop4Realtime": RRSourceChannel.whoop4Realtime.rawValue,
                                                    "whoop4Standard": RRSourceChannel.whoop4Standard.rawValue,
                                                    "lim": limit])
                .map { row in
                    RRInterval(ts: row["ts"], rrMs: row["rrMs"],
                               srcChannel: (row["srcChannel"] as Int?).flatMap(RRSourceChannel.init(rawValue:)),
                               ord: row["ord"] as Int?, seq: row["seq"])
                }
            return OuraRedrainCollapse.withoutRedrainedRuns(rows)
        }
    }
}
