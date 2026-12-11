import Foundation

/// One calendar day of energy balance. `net` is intake − burned: negative is a deficit.
/// Kotlin twin: `EnergyDay`.
public struct EnergyDay: Equatable, Sendable, Identifiable {
    public let day: String
    public let burned: Double?
    public let intake: Double?

    public init(day: String, burned: Double?, intake: Double?) {
        self.day = day; self.burned = burned; self.intake = intake
    }

    public var id: String { day }
    public var net: Double? {
        guard let burned, let intake else { return nil }
        return intake - burned
    }
}

/// Total net energy over a period and the body-mass change it implies (negative = loss).
/// Kotlin twin: `EnergySummary`.
public struct EnergySummary: Equatable, Sendable {
    public let netKcal: Double
    public let countedDays: Int

    public init(netKcal: Double, countedDays: Int) { self.netKcal = netKcal; self.countedDays = countedDays }

    public var kg: Double { netKcal / EnergyBalance.kcalPerKg }
}

/// Merges NOOP's daily burn with logged intake into one row per calendar day.
/// Kotlin twin: `EnergyBalance`.
public enum EnergyBalance {
    /// One `EnergyDay` per day in `from...to` (inclusive, "yyyy-MM-dd"), ascending. Intake takes the
    /// primary series' value for a day and falls back to `fallbackIntake` only where the primary has none.
    /// Kotlin twin: `EnergyBalance.days`.
    public static func days(burned: [(day: String, value: Double)],
                            intake: [(day: String, value: Double)],
                            fallbackIntake: [(day: String, value: Double)],
                            from: String, to: String) -> [EnergyDay] {
        let burnedBy = Dictionary(burned.map { ($0.day, $0.value) }, uniquingKeysWith: { _, last in last })
        var intakeBy = Dictionary(fallbackIntake.map { ($0.day, $0.value) }, uniquingKeysWith: { _, last in last })
        for p in intake { intakeBy[p.day] = p.value }
        return dayRange(from: from, to: to).map { EnergyDay(day: $0, burned: burnedBy[$0], intake: intakeBy[$0]) }
    }

    /// The common rule of thumb for the energy in one kilogram of body fat.
    public static let kcalPerKg = 7_700.0

    /// Net energy summed over days that have both values, leaving out `today` (still in progress).
    /// Kotlin twin: `EnergyBalance.summary`.
    public static func summary(_ days: [EnergyDay], excluding today: String) -> EnergySummary {
        let nets = days.filter { $0.day != today }.compactMap(\.net)
        return EnergySummary(netKcal: nets.reduce(0, +), countedDays: nets.count)
    }

    /// Kotlin twin: `EnergyBalance.dayRange`.
    private static func dayRange(from: String, to: String) -> [String] {
        let fmt = DateFormatter()
        fmt.calendar = Calendar(identifier: .gregorian)
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = TimeZone(identifier: "UTC")
        fmt.dateFormat = "yyyy-MM-dd"
        guard var cur = fmt.date(from: from), let end = fmt.date(from: to) else { return [] }
        var out: [String] = []
        while cur <= end {
            out.append(fmt.string(from: cur))
            cur = cur.addingTimeInterval(86_400)   // UTC: no DST, so a day is always 86 400 s
        }
        return out
    }
}
