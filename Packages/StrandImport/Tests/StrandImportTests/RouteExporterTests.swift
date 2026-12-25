import XCTest
@testable import StrandImport

/// RouteExporter (GPX/FIT) is validated by ROUND-TRIP through ``ActivityFileImporter``: a route + metadata
/// is exported, then re-parsed, and the decoded track/summary must match. This pins the encoders against
/// the app's own decoders (the same ones that read real Strava/Garmin files), so a byte-layout regression
/// in either format is caught in `swift-packages` CI. The Kotlin twin (`RouteExportTest`) asserts the same.
final class RouteExporterTests: XCTestCase {

    private let route = [
        RoutePoint(lat: 37.334900, lon: -122.009000),
        RoutePoint(lat: 37.335200, lon: -122.008400),
        RoutePoint(lat: 37.335900, lon: -122.007700),
        RoutePoint(lat: 37.336500, lon: -122.006900),
    ]
    private let startTs = 1_723_000_000
    private let endTs = 1_723_001_800 // +30 min

    func testGpxRoundTripsThroughTheImporter() {
        let data = RouteExporter.render(.gpx, route: route, startTs: startTs, endTs: endTs,
                                        sport: "running", distanceM: 1234.5)
        XCTAssertEqual(ActivityFileImporter.detectFormat(data: data), .gpx)
        let a = ActivityFileImporter.parse(data: data, filename: "route.gpx").activity
        XCTAssertNotNil(a)
        XCTAssertEqual(a!.route.count, route.count)
        for i in route.indices {
            XCTAssertEqual(a!.route[i].lat, route[i].lat, accuracy: 1e-5)
            XCTAssertEqual(a!.route[i].lon, route[i].lon, accuracy: 1e-5)
        }
        XCTAssertEqual(Int(a!.start.timeIntervalSince1970), startTs)
        XCTAssertEqual(Int(a!.end.timeIntervalSince1970), endTs)
    }

    func testFitRoundTripsThroughTheImporter() {
        let data = RouteExporter.render(.fit, route: route, startTs: startTs, endTs: endTs,
                                        sport: "cycling", distanceM: 1234.5, energyKcal: 210, avgHr: 142, maxHr: 171)
        XCTAssertEqual(ActivityFileImporter.detectFormat(data: data), .fit)
        let a = ActivityFileImporter.parse(data: data, filename: "route.fit").activity
        XCTAssertNotNil(a)
        XCTAssertEqual(a!.route.count, route.count)
        for i in route.indices {
            XCTAssertEqual(a!.route[i].lat, route[i].lat, accuracy: 1e-5)
            XCTAssertEqual(a!.route[i].lon, route[i].lon, accuracy: 1e-5)
        }
        XCTAssertEqual(a!.sport?.lowercased().contains("cycl"), true)
        XCTAssertEqual(a!.distanceM ?? 0, 1234.5, accuracy: 0.5)
        XCTAssertEqual(a!.energyKcal ?? 0, 210, accuracy: 0.5)
        XCTAssertEqual(a!.avgHr, 142)
        XCTAssertEqual(a!.maxHr, 171)
        XCTAssertEqual(Int(a!.start.timeIntervalSince1970), startTs)
        XCTAssertEqual(Int(a!.end.timeIntervalSince1970), endTs)
    }

    func testFitHasValidHeaderAndCrc() {
        let bytes = [UInt8](RouteExporter.render(.fit, route: route, startTs: startTs, endTs: endTs, sport: "run"))
        XCTAssertEqual(Int(bytes[0]), 12)                  // header size
        XCTAssertEqual(Array(bytes[8...11]), Array(".FIT".utf8)) // ".FIT"
        let dataSize = Int(bytes[4]) | (Int(bytes[5]) << 8) | (Int(bytes[6]) << 16) | (Int(bytes[7]) << 24)
        XCTAssertEqual(bytes.count, 12 + dataSize + 2)     // header + body + 2-byte CRC
        let crc = Int(bytes[bytes.count - 2]) | (Int(bytes[bytes.count - 1]) << 8)
        XCTAssertEqual(RouteExporter.fitCrc(Array(bytes[0..<(bytes.count - 2)])), crc)
    }

    func testFitSemicircleHalfTiesRoundAwayFromZeroOnBothPlatforms() {
        // One-point FIT layout: record data starts at byte 50, then local header (1), timestamp (4),
        // and signed little-endian latitude (4). Exercise exact negative half-ties plus positive controls.
        let semicirclesPerDegree = 2_147_483_648.0 / 180.0
        let targets = [-1.5, -0.5, 0.5, 1.5]
        let expected: [Int32] = [-2, -1, 1, 2]
        let expectedPositionBytes: [[UInt8]] = [
            [0xfe, 0xff, 0xff, 0xff], [0xff, 0xff, 0xff, 0xff],
            [0x01, 0x00, 0x00, 0x00], [0x02, 0x00, 0x00, 0x00],
        ]
        let expectedCrcBytes: [[UInt8]] = [[0xb6, 0xee], [0xda, 0x25], [0x1d, 0xf4], [0xaa, 0xe9]]
        let outputs = targets.map { target -> (Int32, [UInt8], [UInt8]) in
            let point = RoutePoint(lat: target / semicirclesPerDegree, lon: 0)
            let bytes = [UInt8](RouteExporter.buildFit(
                route: [point], startTs: startTs, endTs: endTs, sport: "run"
            ))
            let raw = UInt32(bytes[55]) | (UInt32(bytes[56]) << 8)
                | (UInt32(bytes[57]) << 16) | (UInt32(bytes[58]) << 24)
            return (Int32(bitPattern: raw), Array(bytes[55...58]), Array(bytes.suffix(2)))
        }
        XCTAssertEqual(outputs.map(\.0), expected)
        XCTAssertEqual(outputs.map(\.1), expectedPositionBytes)
        XCTAssertEqual(outputs.map(\.2), expectedCrcBytes)
    }

    func testFitWithoutHrDoesNotFabricateHr() {
        // Regression: the FIT "no HR" case must decode to nil HR. validHr accepts 1...300, so a 0xFF
        // sentinel would be misread as a real HR of 255 — the fields must be OMITTED, not sentinelled.
        let data = RouteExporter.render(.fit, route: route, startTs: startTs, endTs: endTs, sport: "walk")
        let a = ActivityFileImporter.parse(data: data, filename: "x.fit").activity
        XCTAssertNotNil(a)
        XCTAssertNil(a!.avgHr)
        XCTAssertNil(a!.maxHr)
        XCTAssertNil(a!.energyKcal)
    }

    // MARK: - Per-point HR

    /// Samples straddling the 4-point route's interpolated times [start, +600, +1200, +1800]: one
    /// BEFORE the first point (never attributed backwards), one between points 1-2, one between points
    /// 2-3 — hold-forward must produce [nil, 120, 150, 150].
    private var hrSamples: [ActivityHRSample] {
        [ActivityHRSample(ts: startTs + 90, bpm: 120),
         ActivityHRSample(ts: startTs + 1_000, bpm: 150)]
    }

    func testAlignHrHoldsForwardAndNeverReachesIntoTheFuture() {
        // Unsorted input: the result must not depend on query order.
        let shuffled = [ActivityHRSample(ts: 25, bpm: 200), ActivityHRSample(ts: 5, bpm: 100)]
        XCTAssertEqual(RouteExporter.alignHr(times: [0, 10, 20, 30], samples: shuffled),
                       [Int?(nil), 100, 100, 200])
        // Empty samples: every point unaligned — the no-HR path.
        XCTAssertEqual(RouteExporter.alignHr(times: [0, 10], samples: []),
                       [Int?](repeating: nil, count: 2))
    }

    func testGpxCarriesPerPointHrAndRoundTrips() {
        let xml = RouteExporter.buildGpx(route: route, startTs: startTs, endTs: endTs,
                                         sport: "running", hrSamples: hrSamples)
        XCTAssertTrue(xml.contains("xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\""))
        // Exactly 3 points carry HR — the first (before the first sample) carries none.
        XCTAssertEqual(xml.components(separatedBy: "<gpxtpx:hr>").count - 1, 3)
        let a = ActivityFileImporter.parse(data: Data(xml.utf8), filename: "r.gpx").activity
        XCTAssertNotNil(a)
        XCTAssertEqual(a!.route.count, route.count)
        XCTAssertEqual(a!.hrSampleCount, 3)
        XCTAssertEqual(a!.hrSamples.map { $0.bpm }, [120, 150, 150])
        XCTAssertEqual(a!.hrSamples.map { $0.ts }, [startTs + 600, startTs + 1200, startTs + 1800])
    }

    func testFitCarriesPerPointHrAndRoundTrips() {
        let data = RouteExporter.render(.fit, route: route, startTs: startTs, endTs: endTs,
                                        sport: "running", hrSamples: hrSamples)
        let a = ActivityFileImporter.parse(data: data, filename: "r.fit").activity
        XCTAssertNotNil(a)
        XCTAssertEqual(a!.route.count, route.count)
        // The leading gap is the FIT 0xFF invalid sentinel, which the decoder must reject rather than
        // read as 255 bpm (validHr accepts 1...300) — 3 samples, not 4.
        XCTAssertEqual(a!.hrSampleCount, 3)
        XCTAssertEqual(a!.hrSamples.map { $0.bpm }, [120, 150, 150])
        XCTAssertEqual(a!.hrSamples.map { $0.ts }, [startTs + 600, startTs + 1200, startTs + 1800])
        XCTAssertFalse(a!.hrSamples.contains { $0.bpm == 255 })
    }

    func testInterpolatedTimesSpanTheWindow() {
        let t = RouteExporter.interpolatedTimes(5, 1000, 2000)
        XCTAssertEqual(t.first, 1000)
        XCTAssertEqual(t.last, 2000)
        XCTAssertEqual(t[2], 1500)
        XCTAssertEqual(RouteExporter.interpolatedTimes(1, 500, 900), [500])
    }

    func testIsoMatchesTheKotlinInstantFormat() {
        // Kotlin's Instant.ofEpochSecond(1_723_000_000).toString() == "2024-08-07T03:06:40Z".
        XCTAssertEqual(RouteExporter.iso(1_723_000_000), "2024-08-07T03:06:40Z")
        XCTAssertEqual(RouteExporter.iso(0), "1970-01-01T00:00:00Z")
    }

    func testCanonicalSportCollapsesAliases() {
        XCTAssertEqual(RouteExporter.canonicalSport("Running"), "run")
        XCTAssertEqual(RouteExporter.canonicalSport("bike"), "cycle")
        XCTAssertEqual(RouteExporter.canonicalSport("Walking"), "walk")
        XCTAssertEqual(RouteExporter.canonicalSport(nil), "other")
    }
}
