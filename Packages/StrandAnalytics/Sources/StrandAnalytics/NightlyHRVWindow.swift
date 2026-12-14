import Foundation
import WhoopProtocol

/// Phase 3, default OFF: one FIXED 5-minute nightly RMSSD window, so a night's HRV is always measured the
/// same way instead of averaged over whatever the night happened to contain.
///
/// FROZEN DEFINITION (literature-style, not tuned on NOOP data; change only with a board decision):
/// 1. `.lastDeep`: the 5 minutes CENTRED in the last deep (SWS) stage segment lasting ≥ 5 minutes.
///    Centred, so the window stays clear of the stage transitions at either edge.
/// 2. `.preWake` fallback: the final 5 minutes before the session end (wake), when no deep segment of
///    ≥ 5 minutes exists.
/// 3. nil: the night is shorter than 5 minutes, or the chosen window has less than 60% beat coverage
///    (clean NN intervals summing to < 180 s), so no value is invented from a gap.
/// RMSSD uses the existing gap-aware clean (range filter + Malik ectopic rejection) so a difference is
/// never taken across a dropped beat. Callers log `logLine` so every value states which window it used.
public enum NightlyHRVWindow {
    /// Opt-in; nothing reads it unless a caller sets this.
    nonisolated(unsafe) public static var enabled = false

    public static let windowSeconds = 300
    public static let minCoverage = 0.6

    public enum Source: String, Equatable, Sendable { case lastDeep, preWake }

    public struct Result: Equatable, Sendable {
        public let rmssd: Double
        public let source: Source
        public let start: Int
        public let end: Int
        public let beats: Int
        public var logLine: String {
            "nightly-hrv window=\(source.rawValue) [\(start),\(end)) beats=\(beats) rmssd=\(String(format: "%.1f", rmssd))ms"
        }
    }

    /// The window the frozen definition selects, or nil for a night shorter than one window.
    public static func selectWindow(stages: [StageSegment], sessionEnd: Int, sessionStart: Int)
        -> (source: Source, start: Int, end: Int)? {
        guard sessionEnd - sessionStart >= windowSeconds else { return nil }
        if let deep = stages.last(where: { $0.stage == "deep" && $0.end - $0.start >= windowSeconds }) {
            let mid = (deep.start + deep.end) / 2
            let start = mid - windowSeconds / 2
            return (.lastDeep, start, start + windowSeconds)
        }
        return (.preWake, sessionEnd - windowSeconds, sessionEnd)
    }

    /// RMSSD over the selected window, or nil (short night / insufficient coverage).
    public static func evaluate(rr: [RRInterval], stages: [StageSegment],
                                sessionStart: Int, sessionEnd: Int) -> Result? {
        guard let w = selectWindow(stages: stages, sessionEnd: sessionEnd, sessionStart: sessionStart) else {
            return nil
        }
        let raw = rr.filter { $0.ts >= w.start && $0.ts < w.end }.map { Double($0.rrMs) }
        let clean = HRVAnalyzer.cleanRRGapAware(raw)
        guard clean.nn.reduce(0, +) >= minCoverage * Double(windowSeconds) * 1000,
              let rmssd = HRVAnalyzer.rmssdGapAware(clean.nn, clean.contiguous) else { return nil }
        return Result(rmssd: rmssd, source: w.source, start: w.start, end: w.end, beats: clean.nn.count)
    }
}
