import XCTest
@testable import StrandImport

/// #1205: Apple Health workout-route import. Every fixture is SYNTHETIC in Apple's exact export structure:
/// coordinates near Null Island (0°, 0°), timestamps in 2001, made-up names/devices. No real data.
final class AppleHealthRoutesTests: XCTestCase {

    // MARK: - Synthetic fixtures

    /// Apple's GPX layout (metadata/time, trk/name, trkseg/trkpt with ele, time and speed/course/hAcc/vAcc).
    private func gpx(startMinute: Int, points: Int = 4) -> String {
        let pts = (0..<points).map { i -> String in
            let m = startMinute + i
            return "<trkpt lon=\"0.00\(i)1\" lat=\"0.00\(i)2\"><ele>1.0</ele><time>2001-01-01T10:\(String(format: "%02d", m)):00Z</time>"
                + "<extensions><speed>1.0</speed><course>0.0</course><hAcc>5.0</hAcc><vAcc>5.0</vAcc></extensions></trkpt>"
        }.joined(separator: "\n      ")
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="Synthetic Fixture" xmlns="http://www.topografix.com/GPX/1/1">
          <metadata>
            <time>2001-01-01T12:00:00Z</time>
          </metadata>
          <trk>
            <name>Route 2001-01-01 10:00am</name>
            <trkseg>
              \(pts)
            </trkseg>
          </trk>
        </gpx>
        """
    }

    /// Apple's export.xml <Workout> layout, with an optional <WorkoutRoute><FileReference>.
    private func workout(type: String, start: String, end: String, routeFile: String?) -> String {
        let route = routeFile.map {
            """
              <WorkoutRoute sourceName="Synthetic Watch" sourceVersion="1.0" device="SyntheticDevice" creationDate="\(end)" startDate="\(start)" endDate="\(end)">
               <MetadataEntry key="HKMetadataKeySyncVersion" value="2"/>
               <FileReference path="\($0)"/>
              </WorkoutRoute>
            """
        } ?? ""
        return """
         <Workout workoutActivityType="HKWorkoutActivityType\(type)" duration="10" durationUnit="min" sourceName="Synthetic Watch" sourceVersion="1.0" device="SyntheticDevice" creationDate="\(end)" startDate="\(start)" endDate="\(end)">
          <MetadataEntry key="HKIndoorWorkout" value="0"/>
          <WorkoutStatistics type="HKQuantityTypeIdentifierDistanceWalkingRunning" startDate="\(start)" endDate="\(end)" sum="1.0" unit="km"/>
        \(route)
         </Workout>
        """
    }

    private func exportXML(_ workouts: [String]) -> String {
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <HealthData locale="en_US">
         <ExportDate value="2001-01-02 00:00:00 +0000"/>
        \(workouts.joined(separator: "\n"))
        </HealthData>
        """
    }

    /// Writes a synthetic export folder (export.xml + workout-routes/) to a fresh temp dir.
    private func makeExport(xml: String, routes: [String: String]) throws -> URL {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("ah-\(UUID().uuidString)", isDirectory: true)
        let dir = root.appendingPathComponent("workout-routes", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try xml.write(to: root.appendingPathComponent("export.xml"), atomically: true, encoding: .utf8)
        for (name, body) in routes { try body.write(to: dir.appendingPathComponent(name), atomically: true, encoding: .utf8) }
        addTeardownBlock { try? FileManager.default.removeItem(at: root) }
        return root
    }

    // MARK: - Path confinement

    func testConfinementAcceptsOnlyARouteFileDirectlyUnderWorkoutRoutes() {
        XCTAssertEqual(AppleHealthRoutes.confinedRoutePath("/workout-routes/route_a.gpx"), "workout-routes/route_a.gpx")
        XCTAssertEqual(AppleHealthRoutes.confinedRoutePath("/WORKOUT-ROUTES/route_a.gpx"), "workout-routes/route_a.gpx")
        for bad in ["/workout-routes/../export.xml", "../workout-routes/a.gpx", "/workout-routes/../../etc/a.gpx",
                    "%2e%2e/workout-routes/a.gpx", "/workout-routes/%2e%2e", "/workout-routes/%252e%252e.gpx",
                    "workout-routes\\a.gpx", "/workout-routes/sub/a.gpx", "/other/a.gpx", "/workout-routes/a.txt",
                    "/workout-routes/a\u{0}.gpx", "/workout-routes/..", "/workout-routes/."] {
            XCTAssertNil(AppleHealthRoutes.confinedRoutePath(bad), bad)
        }
    }

    // MARK: - Attach

    func testFileReferenceAttachesAndTimeFallbackIsUnambiguousOnly() throws {
        let xml = exportXML([
            workout(type: "Running", start: "2001-01-01 10:00:00 +0000", end: "2001-01-01 10:10:00 +0000",
                    routeFile: "/workout-routes/route_ref.gpx"),
            workout(type: "Walking", start: "2001-01-01 12:00:00 +0000", end: "2001-01-01 12:10:00 +0000", routeFile: nil),
        ])
        let root = try makeExport(xml: xml, routes: [
            "route_ref.gpx": gpx(startMinute: 0),
            "route_unref.gpx": gpx(startMinute: 0).replacingOccurrences(of: "T10:", with: "T12:"),   // matches Walking by time
        ])
        let r = try AppleHealthImporter().import(from: root)
        XCTAssertEqual(r.routes.count, 2, "\(r.routeSkips)")
        XCTAssertEqual(r.routes.first { $0.activityType == "Running" }?.points.count, 4)
        XCTAssertEqual(r.routes.first { $0.activityType == "Walking" }?.points.first?.lat ?? 0, 0.0002, accuracy: 1e-12)
    }

    func testAmbiguousTimeMatchIsSkippedNotGuessed() throws {
        let xml = exportXML([
            workout(type: "Running", start: "2001-01-01 10:00:00 +0000", end: "2001-01-01 10:10:00 +0000", routeFile: nil),
            workout(type: "Cycling", start: "2001-01-01 10:00:30 +0000", end: "2001-01-01 10:20:00 +0000", routeFile: nil),
        ])
        let root = try makeExport(xml: xml, routes: ["route_x.gpx": gpx(startMinute: 1)])
        let r = try AppleHealthImporter().import(from: root)
        XCTAssertTrue(r.routes.isEmpty)
        XCTAssertTrue(r.routeSkips.contains { $0.contains("2 workouts within ±60 s") }, "\(r.routeSkips)")
    }

    // MARK: - Hardening

    func testMalformedAndOversizedRoutesAreSkippedWithoutAbortingTheImport() throws {
        let xml = exportXML([
            workout(type: "Running", start: "2001-01-01 10:00:00 +0000", end: "2001-01-01 10:10:00 +0000",
                    routeFile: "/workout-routes/bad.gpx"),
            workout(type: "Walking", start: "2001-01-01 12:00:00 +0000", end: "2001-01-01 12:10:00 +0000",
                    routeFile: "/workout-routes/huge.gpx"),
        ])
        let huge = String(repeating: " ", count: AppleHealthRoutes.maxRouteBytes + 1)
        let root = try makeExport(xml: xml, routes: ["bad.gpx": "<gpx><trk><trkseg><trkpt lat=", "huge.gpx": huge])
        let r = try AppleHealthImporter().import(from: root)
        XCTAssertEqual(r.workouts.count, 2, "the import itself still succeeds")
        XCTAssertTrue(r.routes.isEmpty)
        XCTAssertTrue(r.routeSkips.contains { $0.contains("bad.gpx") && $0.contains("malformed") }, "\(r.routeSkips)")
        XCTAssertTrue(r.routeSkips.contains { $0.contains("huge.gpx") && $0.contains("over") }, "\(r.routeSkips)")
    }

    func testSymlinkLeavingTheExportIsRejected() throws {
        let outside = FileManager.default.temporaryDirectory.appendingPathComponent("outside-\(UUID().uuidString).gpx")
        try gpx(startMinute: 0).write(to: outside, atomically: true, encoding: .utf8)
        addTeardownBlock { try? FileManager.default.removeItem(at: outside) }
        let xml = exportXML([workout(type: "Running", start: "2001-01-01 10:00:00 +0000",
                                     end: "2001-01-01 10:10:00 +0000", routeFile: "/workout-routes/link.gpx")])
        let root = try makeExport(xml: xml, routes: [:])
        try FileManager.default.createSymbolicLink(
            at: root.appendingPathComponent("workout-routes/link.gpx"), withDestinationURL: outside)
        let r = try AppleHealthImporter().import(from: root)
        XCTAssertTrue(r.routes.isEmpty)
        XCTAssertTrue(r.routeSkips.contains { $0.contains("outside the export") }, "\(r.routeSkips)")
    }

    func testUnsafeFileReferenceIsSkipped() throws {
        let xml = exportXML([workout(type: "Running", start: "2001-01-01 10:00:00 +0000",
                                     end: "2001-01-01 10:10:00 +0000", routeFile: "/workout-routes/../export.xml")])
        let r = try AppleHealthImporter().import(from: try makeExport(xml: xml, routes: [:]))
        XCTAssertTrue(r.routes.isEmpty)
        XCTAssertTrue(r.routeSkips.contains { $0.contains("unsafe path") }, "\(r.routeSkips)")
    }
}
