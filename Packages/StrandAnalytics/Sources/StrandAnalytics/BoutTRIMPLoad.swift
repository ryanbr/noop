import Foundation
import WhoopProtocol

/// Default-OFF training-load option: Banister TRIMP accumulated over detected exercise bouts only, fed into
/// a 7/42-day exponentially weighted acute/chronic load (ATL/CTL) in TRIMP units. Never relabelled as
/// Effort, never shown, never scored: it is logged and stored for comparison. Board decisions:
/// - Bout-only. Banister defined TRIMP per exercise session; integrating the whole day would count
///   non-exercise HR (stress, caffeine, heat) as load. Bouts come from the existing workout detector.
/// - One HR path. `maxHR` is the SAME effective HRmax the day's Effort uses (#2438) and `restingHR` the
///   same nightly RHR the recovery path uses; this type takes them, it never derives its own.
/// - Sex-specific Banister k/b (0.64/1.92 male, 0.86/1.67 female, `StrainScorer`). Unset sex → nil, never
///   a silent male default.
/// - Missing ≠ 0. A worn rest day is a real 0 and decays the loads; a not-worn day is NOT fed as 0: the
///   loads carry unchanged and the point is flagged low-confidence. Whether a day counts as worn is the
///   caller's existing wear rule, passed in, not a new threshold here.
/// No EPOC term: Firstbeat's EPOC model has no published closed form, so none is implied or approximated.
public enum BoutTRIMPLoad {
    /// Opt-in; nothing reads it unless a caller sets this.
    nonisolated(unsafe) public static var enabled = false

    /// Banister TRIMP over the samples that fall inside `bouts` ([start, end) unix seconds). Durations are
    /// taken from the full-day series so a sample's minutes do not change because its neighbours were
    /// outside a bout. nil when sex, resting HR or HRmax is unknown, or HRmax ≤ resting HR.
    public static func dailyTRIMP(hr: [HRSample], bouts: [(start: Int, end: Int)],
                                  restingHR: Double?, maxHR: Double?, sexF: Bool?) -> Double? {
        guard let sexF, let rhr = restingHR, let hrMax = maxHR, hrMax > rhr else { return nil }
        let durations = StrainScorer.sampleDurationsMinutes(hr)
        var inHR: [HRSample] = [], inDur: [Double] = []
        for i in hr.indices where bouts.contains(where: { hr[i].ts >= $0.start && hr[i].ts < $0.end }) {
            inHR.append(hr[i]); inDur.append(durations[i])
        }
        return StrainScorer.banisterTRIMP(inHR, restingHR: rhr, hrReserve: hrMax - rhr, durations: inDur,
                                          StrainScorer.banisterCoefficients(sexF: sexF))
    }

    /// A not-worn gap longer than this many consecutive days resets the model to unprimed: a carried CTL is
    /// stale after a week, and the person may have trained or rested meanwhile (board, Ravi).
    public static let maxCarriedGapDays = 7

    public struct Day: Equatable, Sendable {
        public let day: String
        /// The caller decided this day was worn. Source of truth for off-wrist time is
        /// `AnalyticsEngine.offWristIntervals`; no day-level coverage threshold exists to reuse.
        /// ponytail: `worn` is a caller input until StrandAnalytics owns ONE day-level wear rule; add it
        /// there (from offWristIntervals coverage) when a second caller needs the same decision.
        public let worn: Bool
        /// Bout TRIMP for the day; nil when it could not be computed (unknown sex/RHR/HRmax).
        public let trimp: Double?
        public init(day: String, worn: Bool, trimp: Double?) { self.day = day; self.worn = worn; self.trimp = trimp }
    }

    public struct Point: Equatable, Sendable {
        public let day: String
        /// nil while unprimed (cold start, or after a not-worn gap longer than `maxCarriedGapDays`).
        public let acute: Double?
        public let chronic: Double?
        /// A not-worn or uncomputable day inside the acute window, or the model is still priming.
        public let lowConfidence: Bool
    }

    /// ATL/CTL with the standard TrainingLoadEngine constants (τ 7 / 42 days, alpha = 1 − e^(−1/τ),
    /// primed on the mean of the first `primeDays` usable days). Days must be calendar-contiguous, oldest
    /// first; a calendar gap is the caller's not-worn day, not something to skip.
    public static func trainingLoad(days: [Day],
                                    configuration: TrainingLoadEngine.Configuration = .standard) -> [Point] {
        let aA = 1 - exp(-1 / configuration.acuteTimeConstantDays)
        let aC = 1 - exp(-1 / configuration.chronicTimeConstantDays)
        let window = Int(configuration.acuteTimeConstantDays.rounded())
        var atl = 0.0, ctl = 0.0, primed = false, primeBuf: [Double] = []
        var lastUnusable = Int.min / 2
        var gapRun = 0
        var out: [Point] = []
        for (i, d) in days.enumerated() {
            let load: Double? = d.worn ? d.trimp : nil
            if load == nil {
                gapRun += 1
                if gapRun > maxCarriedGapDays { primed = false; primeBuf = []; atl = 0; ctl = 0 }
            } else {
                gapRun = 0
            }
            if let x = load {
                if primed {
                    atl += aA * (x - atl); ctl += aC * (x - ctl)
                } else {
                    primeBuf.append(x)
                    if primeBuf.count >= configuration.primeDays {
                        let m = primeBuf.reduce(0, +) / Double(primeBuf.count)
                        atl = m; ctl = m; primed = true
                    }
                }
            } else {
                lastUnusable = i   // not worn (or no TRIMP): carry the loads, do not feed 0
            }
            out.append(Point(day: d.day, acute: primed ? atl : nil, chronic: primed ? ctl : nil,
                             lowConfidence: !primed || i - lastUnusable < window))
        }
        return out
    }
}
