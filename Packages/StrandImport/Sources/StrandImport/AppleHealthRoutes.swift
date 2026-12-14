import Foundation
import ZIPFoundation

/// One GPS fix of an imported Apple Health route.
public struct AppleHealthRoutePoint: Sendable, Equatable {
    public var lat: Double
    public var lon: Double
    public var tMs: Int64
    public init(lat: Double, lon: Double, tMs: Int64) { self.lat = lat; self.lon = lon; self.tMs = tMs }
}

/// #1205: a workout route from an Apple Health export's `workout-routes/*.gpx`, attached to one workout.
public struct AppleHealthRoute: Sendable, Equatable {
    public var workoutStart: Date
    public var activityType: String
    public var points: [AppleHealthRoutePoint]
    public init(workoutStart: Date, activityType: String, points: [AppleHealthRoutePoint]) {
        self.workoutStart = workoutStart; self.activityType = activityType; self.points = points
    }
}

/// #1205: import the GPX routes an Apple Health export ships beside export.xml.
/// - Attach by the workout's own `<FileReference>`; time matching is only a fallback for route files no
///   workout references, and an ambiguous match (more than one workout within ±60 s) is skipped, never
///   guessed.
/// - Untrusted paths: percent-decoded, then confined to exactly `workout-routes/<file>.gpx` by path
///   components (no "..", ".", backslash, NUL, leftover "%", or extra directories); folder reads resolve
///   symlinks and must stay under the export root; zip entries must be regular files.
/// - Size caps: a route file over `maxRouteBytes` or with more than `maxPoints` fixes is skipped and logged;
///   a malformed GPX is skipped and logged. Nothing here aborts the import.
private struct RouteTooLarge: Error {}

public enum AppleHealthRoutes {
    public static let routesDir = "workout-routes"
    public static let maxRouteBytes = 20 << 20      // 20 MB decompressed per GPX
    public static let maxPoints = 200_000
    public static let matchSlackSeconds: TimeInterval = 60

    /// Reads route files by canonical path ("workout-routes/<name>"). `list` gives every route file present.
    public struct Reader {
        public var list: () -> [String]
        public var read: (String) -> ReadOutcome
        public init(list: @escaping () -> [String], read: @escaping (String) -> ReadOutcome) {
            self.list = list; self.read = read
        }
    }

    public enum ReadOutcome: Equatable { case data(Data), missing, tooLarge, unsafe }

    /// Canonical "workout-routes/<name>.gpx" for an untrusted FileReference path, or nil if it could leave
    /// the routes directory in any way.
    public static func confinedRoutePath(_ ref: String) -> String? {
        guard let decoded = ref.removingPercentEncoding, !decoded.contains("%"),
              !decoded.contains("\\"), !decoded.contains("\0") else { return nil }
        let parts = decoded.split(separator: "/", omittingEmptySubsequences: true).map(String.init)
        guard parts.count == 2, parts[0].lowercased() == routesDir,
              parts[1] != "..", parts[1] != ".", parts[1].lowercased().hasSuffix(".gpx") else { return nil }
        return routesDir + "/" + parts[1]
    }

    /// Reader over an export folder. A file must resolve (symlinks included) inside `root`.
    public static func folderReader(root: URL) -> Reader {
        let base = root.standardizedFileURL.resolvingSymlinksInPath().path
        let dir = root.appendingPathComponent(routesDir, isDirectory: true)
        return Reader(
            list: {
                let names = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
                return names.filter { $0.lowercased().hasSuffix(".gpx") }.map { routesDir + "/" + $0 }
            },
            read: { canonical in
                let url = root.appendingPathComponent(canonical).standardizedFileURL.resolvingSymlinksInPath()
                guard url.path.hasPrefix(base + "/") else { return .unsafe }
                guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
                      (attrs[.type] as? FileAttributeType) == .typeRegular else { return .missing }
                if let size = attrs[.size] as? Int, size > maxRouteBytes { return .tooLarge }
                return (try? Data(contentsOf: url)).map { .data($0) } ?? .missing
            })
    }

    /// Reader over the export zip. Entries match by their last two path components; only regular files.
    public static func zipReader(_ archive: Archive) -> Reader {
        func canonical(_ entryPath: String) -> String? {
            let parts = entryPath.split(separator: "/").map(String.init)
            guard parts.count >= 2 else { return nil }
            return confinedRoutePath(parts[parts.count - 2] + "/" + parts[parts.count - 1])
        }
        return Reader(
            list: { archive.compactMap { $0.type == .file ? canonical($0.path) : nil } },
            read: { want in
                guard let entry = archive.first(where: { $0.type == .file && canonical($0.path) == want })
                else { return .missing }
                if Int64(entry.uncompressedSize) > Int64(maxRouteBytes) { return .tooLarge }
                var data = Data()
                do {
                    _ = try archive.extract(entry, bufferSize: 1 << 16) { chunk in
                        data.append(chunk)
                        if data.count > maxRouteBytes { throw RouteTooLarge() }
                    }
                } catch { return .tooLarge }
                return .data(data)
            })
    }

    /// Parse every route and attach it to its workout; skips go to `result.routeSkips`.
    public static func attach(to result: inout AppleHealthImportResult, reader: Reader) {
        var routes: [AppleHealthRoute] = [], skips: [String] = []
        var referenced = Set<String>()
        func load(_ path: String) -> [AppleHealthRoutePoint]? {
            switch reader.read(path) {
            case .missing: skips.append("route \(path): file missing"); return nil
            case .tooLarge: skips.append("route \(path): over \(maxRouteBytes) bytes"); return nil
            case .unsafe: skips.append("route \(path): resolves outside the export"); return nil
            case .data(let d):
                guard let samples = GpxParser.trackSamples(data: d) else {
                    skips.append("route \(path): malformed GPX"); return nil
                }
                let pts = samples.compactMap { s -> AppleHealthRoutePoint? in
                    guard let p = s.point, let t = s.time else { return nil }
                    return AppleHealthRoutePoint(lat: p.lat, lon: p.lon, tMs: Int64(t.timeIntervalSince1970 * 1000))
                }
                guard pts.count <= maxPoints else { skips.append("route \(path): over \(maxPoints) points"); return nil }
                guard pts.count >= 2 else { skips.append("route \(path): fewer than 2 timed fixes"); return nil }
                return pts
            }
        }
        // 1. By the workout's own FileReference.
        for w in result.workouts {
            guard let ref = w.routeFile else { continue }
            guard let path = confinedRoutePath(ref) else { skips.append("route \(ref): unsafe path"); continue }
            referenced.insert(path)
            if let pts = load(path) { routes.append(AppleHealthRoute(workoutStart: w.start, activityType: w.activityType, points: pts)) }
        }
        // 2. Fallback for route files no workout references: by time, unambiguous only.
        let attached = Set(routes.map { $0.workoutStart })
        for path in reader.list() where !referenced.contains(path) {
            guard let pts = load(path), let first = pts.first else { continue }
            let t = Date(timeIntervalSince1970: Double(first.tMs) / 1000)
            let hits = result.workouts.filter {
                t >= $0.start.addingTimeInterval(-matchSlackSeconds) && t <= $0.end.addingTimeInterval(matchSlackSeconds)
            }
            guard hits.count == 1, let w = hits.first else {
                skips.append("route \(path): \(hits.isEmpty ? "no" : "\(hits.count)") workouts within ±60 s, skipped")
                continue
            }
            guard !attached.contains(w.start) else { skips.append("route \(path): workout already has a route"); continue }
            routes.append(AppleHealthRoute(workoutStart: w.start, activityType: w.activityType, points: pts))
        }
        result.routes = routes
        result.routeSkips = skips
    }
}
