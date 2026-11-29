import Foundation
import MachO

/// On-disk copy of `IntelligenceEngine`'s per-night scan cache, one binary property list per night (#1538).
///
/// A re-score that iOS kills at night 15 of 21 used to lose all fifteen, and the next process began at
/// `dayCache reused=0/21` and paid the full cold cost again, in the same background budget that had just
/// killed it. Each freshly scored night is written as it completes, so the next launch resumes where the
/// killed pass stopped.
///
/// A file is trusted only when its header matches on all three of `formatVersion` (this file's layout),
/// `executableID` (the code that scored it, see `currentExecutableID`) and `configSig` (the pass-global scoring
/// config, the same string that drops the in-memory cache). Any mismatch, or a file that does not decode,
/// is deleted and read as a miss, so the worst a bad file can cost is the re-score it was meant to save.
///
/// Property lists rather than JSON because the binary form keeps every Double bit for bit (a NaN included, as
/// the canonical quiet NaN), which is what lets a warm pass store the same rows as a cold one.
///
/// Kotlin keeps its in-memory cache; Android has no background CPU limit of this kind.
struct DayScanCacheStore {
    static let formatVersion = 1

    let directory: URL
    let executableID: String

    init(directory: URL, executableID: String) {
        self.directory = directory
        self.executableID = executableID
    }

    /// Writes and prunes run here, one at a time and off the main actor, so the scoring loop never waits on the
    /// disk and a prune cannot overtake a save still in flight. Shared by every store value: the directory is
    /// the only thing a value owns, and serialising two directories against each other costs nothing.
    private static let queue = DispatchQueue(label: "noop.dayscan-cache", qos: .utility)

    /// Header and payload share one file. The header decodes on its own (a plist decoder ignores the keys a
    /// type does not name), so a stale file is rejected on the header alone,
    /// and the Codable `DayResult` values are not built for it.
    private struct Header: Codable {
        var formatVersion: Int
        var executableID: String
        var configSig: String
    }

    private struct File: Codable {
        var formatVersion: Int
        var executableID: String
        var configSig: String
        var entry: IntelligenceEngine.CachedDayScan
    }

    private static let fileExtension = "plist"

    private func url(forDay day: String) -> URL {
        directory.appendingPathComponent(day).appendingPathExtension(Self.fileExtension)
    }

    /// Every night on disk that this build can still use under `configSig`, keyed by day. Files that cannot be
    /// used are deleted on the way past. Waits for writes already queued, so a load never races a save.
    func load(configSig: String) -> [String: IntelligenceEngine.CachedDayScan] {
        Self.queue.sync {
            let fm = FileManager.default
            guard let names = try? fm.contentsOfDirectory(atPath: directory.path) else { return [:] }
            var out: [String: IntelligenceEngine.CachedDayScan] = [:]
            for name in names where name.hasSuffix("." + Self.fileExtension) {
                let day = String(name.dropLast(Self.fileExtension.count + 1))
                let fileURL = directory.appendingPathComponent(name)
                guard let data = try? Data(contentsOf: fileURL),
                      let header = try? PropertyListDecoder().decode(Header.self, from: data),
                      header.formatVersion == Self.formatVersion,
                      header.executableID == executableID,
                      header.configSig == configSig,
                      let file = try? PropertyListDecoder().decode(File.self, from: data) else {
                    try? fm.removeItem(at: fileURL)
                    continue
                }
                out[day] = file.entry
            }
            return out
        }
    }

    /// Whether a night scored from `gravityRows` gravity rows may go to disk. A day with fewer than two has no
    /// motion, so the engine may score it from stored sleep sessions that the per-day key does not witness (a
    /// later Apple Health import changes the answer with the key unmoved). Such a night stays in memory only.
    /// The threshold is the engine's own no-motion gate (`grav.count < 2`).
    static func persistsDay(gravityRows: Int) -> Bool { gravityRows >= 2 }

    /// Queues one night for writing. Failures are swallowed: the in-memory cache already holds the night, and
    /// a night that did not reach the disk is only a re-score on the next launch.
    func save(day: String, entry: IntelligenceEngine.CachedDayScan, configSig: String) {
        let target = url(forDay: day)
        let dir = directory
        let file = File(formatVersion: Self.formatVersion, executableID: executableID,
                        configSig: configSig, entry: entry)
        Self.queue.async {
            let enc = PropertyListEncoder()
            enc.outputFormat = .binary
            guard let data = try? enc.encode(file) else { return }
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try? data.write(to: target, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }

    /// Deletes every night whose day is not in `days`, so the directory cannot outgrow the scored window.
    func prune(keeping days: Set<String>) {
        let dir = directory
        Self.queue.async {
            let fm = FileManager.default
            guard let names = try? fm.contentsOfDirectory(atPath: dir.path) else { return }
            for name in names where name.hasSuffix("." + Self.fileExtension) {
                let day = String(name.dropLast(Self.fileExtension.count + 1))
                if !days.contains(day) { try? fm.removeItem(at: dir.appendingPathComponent(name)) }
            }
        }
    }

    /// Blocks until every queued write and prune has finished. For tests, which read the directory directly.
    func flush() {
        Self.queue.sync {}
    }

    // MARK: - Executable identity

    /// Identifies the code that produced a cached night: the `LC_UUID` of the main executable, which the linker
    /// regenerates on every build. `CFBundleVersion` is not enough, because a sideloaded development build keeps
    /// the build number while its analytics code changes (`project.yml` `CURRENT_PROJECT_VERSION`), and would
    /// then serve a scan scored by older code.
    ///
    /// A debug build of an iOS app can be a thin launcher with its code in a `<name>.debug.dylib` inside the
    /// bundle, and the launcher's UUID does not move when that code does. So the UUIDs of every image loaded
    /// from the app bundle are folded in with the main executable's. System frameworks are left out: they only
    /// change with an OS update, which is rare and not a reason to throw scores away.
    ///
    /// Falls back to `CFBundleVersion` only when no UUID can be read, and says so once.
    static func currentExecutableID() -> String { memoizedExecutableID }

    private static let memoizedExecutableID: String = {
        if let uuids = bundleImageUUIDs(), !uuids.isEmpty { return uuids.joined(separator: "+") }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "unknown"
        NSLog("DayScanCacheStore: executable UUID unreadable, keying on CFBundleVersion %@", version)
        return "bundle:" + version
    }()

    /// UUIDs of image 0 (the main executable) and of every other image whose path lies inside the app bundle.
    private static func bundleImageUUIDs() -> [String]? {
        let bundlePath = Bundle.main.bundlePath
        var out: [String] = []
        for index in 0..<_dyld_image_count() {
            guard let header = _dyld_get_image_header(index) else { continue }
            if index != 0 {
                guard let name = _dyld_get_image_name(index), String(cString: name).hasPrefix(bundlePath) else { continue }
            }
            if let uuid = lcUUID(of: header) { out.append(uuid) }
        }
        return out
    }

    private static func lcUUID(of header: UnsafePointer<mach_header>) -> String? {
        let base = UnsafeRawPointer(header)
        guard header.pointee.magic == MH_MAGIC_64 else { return nil }
        let count = base.assumingMemoryBound(to: mach_header_64.self).pointee.ncmds
        var cursor = base + MemoryLayout<mach_header_64>.size
        for _ in 0..<count {
            let command = cursor.assumingMemoryBound(to: load_command.self).pointee
            if command.cmd == UInt32(LC_UUID) {
                return UUID(uuid: cursor.assumingMemoryBound(to: uuid_command.self).pointee.uuid).uuidString
            }
            guard command.cmdsize > 0 else { return nil }
            cursor += Int(command.cmdsize)
        }
        return nil
    }
}
