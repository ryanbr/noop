// Lipponen & Tarvainen (2019) RR artifact detection and correction — default OFF.
//
// "A robust algorithm for heart rate variability time series artefact correction using novel beat
// classification", J Med Eng Technol 43(3):173-181. Literature-default constants (alpha 5.2, c1 0.13,
// c2 0.17, 91-beat quartile-deviation window, 11-beat median filter), as also shipped by NeuroKit2's
// `signal_fixpeaks(method="kubios")`. Not tuned on NOOP data.
//
// The production path is unchanged: `cleanRR(_:)` still runs range filter → Malik ectopic rejection.
// Callers opt in through `cleanRR(_:artifactCorrection: true)` and log `correctedFraction` per night;
// a night above `ltLowQualityFraction` is low quality and must be kept out of baselines.
// Kotlin twin needed: android/app/src/main/java/com/noop/analytics/HrvAnalyzer.kt (not yet written).

extension HRVAnalyzer {
    /// Fraction of detected missed/extra/ectopic beats above which a night is flagged low quality (5%).
    public static let ltLowQualityFraction = 0.05

    static let ltAlpha = 5.2
    static let ltC1 = 0.13
    static let ltC2 = 0.17
    static let ltQDWindow = 91
    static let ltMedWindow = 11

    public enum RRArtifact: Equatable, Sendable { case ectopic, missed, extra, longShort }

    public struct ArtifactCorrection: Equatable, Sendable {
        public let rr: [Double]
        /// Beats corrected (any class) / input beats. Diagnostic only.
        public let correctedFraction: Double
        public let counts: [String: Int]
        /// Beats labelled missed + extra + ectopic / input beats; drives `lowQuality`.
        public let artifactFraction: Double
        public var lowQuality: Bool { artifactFraction > HRVAnalyzer.ltLowQualityFraction }
    }

    /// Opt-in full clean: Lipponen–Tarvainen correction before the existing range + Malik pass.
    public static func cleanRR(_ rr: [Double], artifactCorrection: Bool) -> [Double] {
        artifactCorrection ? cleanRR(correctArtifacts(rr).rr) : cleanRR(rr)
    }

    /// Classify every beat, then correct: missed → split in two, extra → merge with the next beat,
    /// ectopic / long-short → replace with the mean of its neighbours.
    public static func correctArtifacts(_ rr: [Double]) -> ArtifactCorrection {
        let types = classifyArtifacts(rr)
        var counts: [String: Int] = [:]
        var out: [Double] = []
        out.reserveCapacity(rr.count + 8)
        var i = 0
        while i < rr.count {
            guard let t = types[i] else { out.append(rr[i]); i += 1; continue }
            counts["\(t)", default: 0] += 1
            switch t {
            case .missed:
                out.append(rr[i] / 2); out.append(rr[i] / 2)
            case .extra where i + 1 < rr.count:
                out.append(rr[i] + rr[i + 1]); i += 1
            default:
                let prev = out.last ?? (i + 1 < rr.count ? rr[i + 1] : rr[i])
                let next = i + 1 < rr.count && types[i + 1] == nil ? rr[i + 1] : prev
                out.append((prev + next) / 2)
            }
            i += 1
        }
        let n = counts.values.reduce(0, +)
        let a = ["missed", "extra", "ectopic"].reduce(0) { $0 + counts[$1, default: 0] }
        let total = Double(max(rr.count, 1))
        return ArtifactCorrection(rr: out, correctedFraction: Double(n) / total, counts: counts,
                                  artifactFraction: Double(a) / total)
    }

    /// Per-beat artifact class (nil = normal). Follows the paper's decision rules on dRR and mRR.
    static func classifyArtifacts(_ rr: [Double]) -> [RRArtifact?] {
        let n = rr.count
        var types = [RRArtifact?](repeating: nil, count: n)
        guard n >= 4 else { return types }

        var drrs = [Double](repeating: 0, count: n)
        for k in 1..<n { drrs[k] = rr[k] - rr[k - 1] }
        drrs[0] = drrs[1...].reduce(0, +) / Double(n - 1)
        let th1 = quartileDeviation(drrs.map(abs)).map { ltAlpha * $0 }
        for k in 0..<n { drrs[k] /= max(th1[k], 1e-9) }

        let medrr = medianFilter(rr, ltMedWindow)
        var mrrs = (0..<n).map { rr[$0] - medrr[$0] }
        for k in 0..<n where mrrs[k] < 0 { mrrs[k] *= 2 }   // paper: negative mRR doubled
        let th2 = quartileDeviation(mrrs.map(abs)).map { ltAlpha * $0 }
        for k in 0..<n { mrrs[k] /= max(th2[k], 1e-9) }

        func d(_ k: Int) -> Double { k >= 0 && k < n ? drrs[k] : 0 }
        var i = 0
        while i < n - 1 {
            let di = drrs[i]
            if abs(di) <= 1 { i += 1; continue }
            let s12 = di > 0 ? max(d(i - 1), d(i + 1)) : min(d(i - 1), d(i + 1))
            if (di > 1 && s12 < -ltC1 * di - ltC2) || (di < -1 && s12 > -ltC1 * di + ltC2) {
                types[i] = .ectopic; i += 1; continue
            }
            let s22 = di >= 0 ? min(d(i + 1), d(i + 2)) : max(d(i + 1), d(i + 2))
            let longShort = (di < -1 && s22 > 1) || abs(mrrs[i]) > 3 || (di > 1 && s22 < -1)
            if !longShort { i += 1; continue }
            if abs(rr[i] / 2 - medrr[i]) < th2[i] {
                types[i] = .missed
            } else if i + 1 < n, abs(rr[i] + rr[i + 1] - medrr[i]) < th2[i] {
                types[i] = .extra
            } else {
                types[i] = .longShort
            }
            i += 1
        }
        return types
    }

    /// Rolling quartile deviation (q75 − q25) / 2 over a centred `ltQDWindow`-beat window.
    static func quartileDeviation(_ x: [Double]) -> [Double] {
        let half = ltQDWindow / 2
        return x.indices.map { k in
            let w = x[max(0, k - half)...min(x.count - 1, k + half)].sorted()
            return (quantile(w, 0.75) - quantile(w, 0.25)) / 2
        }
    }

    static func medianFilter(_ x: [Double], _ width: Int) -> [Double] {
        let half = width / 2
        return x.indices.map { median(Array(x[max(0, $0 - half)...min(x.count - 1, $0 + half)])) }
    }

    private static func quantile(_ sorted: [Double], _ q: Double) -> Double {
        let pos = q * Double(sorted.count - 1)
        let lo = Int(pos), hi = min(lo + 1, sorted.count - 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - Double(lo))
    }
}
