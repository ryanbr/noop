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
///    (clean NN intervals summing to < 180 s) or fewer than 200 clean NN intervals (180 s at a low heart
///    rate is too few beats), so no value is invented from a gap.
/// 4. The two window types are NOT interchangeable (SWS is vagal-dominant; pre-wake is often REM/light and
///    lower). Baselines are kept per type: `lnZScore` compares a night only with prior nights of the SAME
///    type and returns nil when tonight's type is not the history's strict majority (board, Okafor).
/// 5. With LT correction on, the window is cleaned through the same LT path as the baseline nights, and a
///    night LT flags low-quality is marked so the baseline excludes it (board, Ravi).
/// OPEN (board, Lind): wrist SWS staging is weak. If co-wear shows lastDeep overlaps the reference Deep on
/// < 50% of nights, the frozen definition falls back to preWake only.
/// RMSSD uses the existing gap-aware clean (range filter + Malik ectopic rejection) so a difference is
/// never taken across a dropped beat. Callers log `logLine` so every value states which window it used.
public enum NightlyHRVWindow {
    /// Opt-in; nothing reads it unless a caller sets this.
    nonisolated(unsafe) public static var enabled = false

    public static let windowSeconds = 300
    public static let minCoverage = 0.6
    public static let minBeats = 200

    public enum Source: String, Equatable, Sendable { case lastDeep, preWake }

    public struct Result: Equatable, Sendable {
        public let rmssd: Double
        public let source: Source
        public let start: Int
        public let end: Int
        public let beats: Int
        /// LT flagged this window low-quality (only ever true with artifact correction on).
        public let lowQuality: Bool
        public var logLine: String {
            "nightly-hrv window=\(source.rawValue) [\(start),\(end)) beats=\(beats) rmssd=\(String(format: "%.1f", rmssd))ms lowQuality=\(lowQuality)"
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
                                sessionStart: Int, sessionEnd: Int, artifactCorrection: Bool = false) -> Result? {
        guard let w = selectWindow(stages: stages, sessionEnd: sessionEnd, sessionStart: sessionStart) else {
            return nil
        }
        var raw = rr.filter { $0.ts >= w.start && $0.ts < w.end }.map { Double($0.rrMs) }
        var lowQuality = false
        if artifactCorrection {
            let c = HRVAnalyzer.correctArtifacts(raw)
            raw = c.rr; lowQuality = c.lowQuality
        }
        let clean = HRVAnalyzer.cleanRRGapAware(raw)
        guard clean.nn.count >= minBeats,
              clean.nn.reduce(0, +) >= minCoverage * Double(windowSeconds) * 1000,
              let rmssd = HRVAnalyzer.rmssdGapAware(clean.nn, clean.contiguous) else { return nil }
        return Result(rmssd: rmssd, source: w.source, start: w.start, end: w.end, beats: clean.nn.count,
                      lowQuality: lowQuality)
    }

    /// Co-wear report line (board, Okafor): how often the per-type z was nil, and the window-type mix.
    /// Above `preWakeOnlyNilRate` of nights nil is the evidence for freezing the definition to preWake only.
    public static let preWakeOnlyNilRate = 0.30

    public static func nilRateLine(nights: [(result: Result?, z: Double?)]) -> String {
        let n = nights.count
        let nilZ = nights.filter { $0.z == nil }.count
        let deep = nights.filter { $0.result?.source == .lastDeep }.count
        let pre = nights.filter { $0.result?.source == .preWake }.count
        let rate = n == 0 ? 0 : Double(nilZ) / Double(n)
        return "nightly-hrv nil-rate nights=\(n) zNil=\(nilZ) rate=\(String(format: "%.2f", rate)) "
            + "lastDeep=\(deep) preWake=\(pre) preWakeOnlyEvidence=\(rate > preWakeOnlyNilRate)"
    }

    /// Per-type baseline (board, Okafor): ln-RMSSD z of tonight against prior nights of the SAME window
    /// type only, via `HRVReadiness.lnZScore`. nil when tonight's type is not the strict majority of the
    /// valid history (a type flip would inject a fake swing), or when lnZScore itself returns nil.
    /// Low-quality nights (LT on) are excluded from the baseline.
    public static func lnZScore(tonight: Result, history: [Result?]) -> Double? {
        let valid = history.compactMap { $0 }
        let same = valid.filter { $0.source == tonight.source }.count
        guard same * 2 > valid.count else { return nil }
        let sameType = history.map { r -> Result? in r?.source == tonight.source ? r : nil }
        return HRVReadiness.lnZScore(tonight: tonight.rmssd, history: sameType.map { $0?.rmssd },
                                     lowQuality: sameType.map { $0?.lowQuality ?? false })
    }
}
