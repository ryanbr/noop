/// Daily percentages stay on NOOP's stored scale, even when Effort is displayed out of 21.
enum PulseProgress {
    static func fraction(_ percent: Double?) -> Double? {
        guard let percent, percent.isFinite else { return nil }
        return max(0, min(1, percent / 100))
    }

    static func targetLabels(_ band: ClosedRange<Int>, on21: Bool) -> ClosedRange<Int> {
        guard !on21 else { return band }
        func label(_ value: Int) -> Int { Int((Double(value) * 100 / 21).rounded()) }
        return label(band.lowerBound)...label(band.upperBound)
    }
}
