import Charts
import StrandAnalytics
import StrandDesign
import SwiftUI

/// Calories burned (NOOP's whole-day HR estimate) vs. calories eaten (Apple Health / nutrition
/// import) per day, the net between them, and the body-mass change that net implies over the period.
/// Loss reads green, gain red.
struct EnergyView: View {
    @EnvironmentObject var repo: Repository

    @State private var range: ExploreRange = .week
    @State private var days: [EnergyDay] = []
    @State private var today = ""
    @State private var selectedDate: Date?
    @State private var scrollX = Date()

    private static let ranges: [ExploreRange] = [.week, .twoWeeks, .month, .quarter]
    private static let burnedColor = StrandPalette.metricAmber
    private static let intakeColor = StrandPalette.metricCyan
    /// Days on screen at once; longer ranges scroll horizontally instead of squeezing every bar in.
    private var visibleDays: Int { min(range.rawValue, 14) }

    private var summary: EnergySummary { EnergyBalance.summary(days, excluding: today) }
    private var pastDayCount: Int { days.filter { $0.day != today }.count }
    private var hasIntake: Bool { days.contains { $0.intake != nil } }

    /// The tapped day, else the latest day with any value.
    private var readoutDay: EnergyDay? {
        if let sel = selectedDate.map(Repository.dayString), let d = days.first(where: { $0.day == sel }) { return d }
        return days.last { $0.burned != nil || $0.intake != nil }
    }

    var body: some View {
        ScreenScaffold(title: "Energy",
                       subtitle: "Calories eaten against calories burned.",
                       onRefresh: { await reload() },
                       topBackground: liquidScaffoldSky()) {
            VStack(alignment: .leading, spacing: NoopMetrics.sectionGap) {
                SegmentedPillControl(Self.ranges, selection: $range, adaptsToAvailableWidth: true) { $0.label }
                outcomeCard
                if hasIntake {
                    chartCard
                } else {
                    Text("No calories eaten in this range yet. Log food in an app that writes Dietary Energy to Apple Health, then pull to refresh.")
                        .font(StrandFont.subhead)
                        .foregroundStyle(StrandPalette.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Text("Weight change uses 7,700 kcal ≈ 1 kg of body fat, a rough rule of thumb. Burned is NOOP's estimate from heart rate while the strap was connected. Only days with both burned and eaten count; today is left out until it ends.")
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .task(id: range) { await reload() }
    }

    // MARK: - Outcome

    private var outcomeCard: some View {
        StrandCard {
            VStack(alignment: .leading, spacing: 6) {
                Text("Last \(range.rawValue) days")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
                if summary.countedDays > 0 {
                    let color = Self.netColor(summary.netKcal)
                    Text(Self.kgText(summary.kg))
                        .font(StrandFont.rounded(40, weight: .bold))
                        .foregroundStyle(color)
                    Text(summary.netKcal > 0 ? String(localized: "Estimated weight gained")
                                              : String(localized: "Estimated fat lost"))
                        .font(StrandFont.headline)
                        .foregroundStyle(color)
                    Text("\(Self.signed(summary.netKcal)) kcal net · \(summary.countedDays) of \(pastDayCount) days logged")
                        .font(StrandFont.subhead)
                        .foregroundStyle(StrandPalette.textSecondary)
                } else {
                    Text("—")
                        .font(StrandFont.rounded(40, weight: .bold))
                        .foregroundStyle(StrandPalette.textTertiary)
                    Text("No complete days yet. A day counts once it has both burned and eaten.")
                        .font(StrandFont.subhead)
                        .foregroundStyle(StrandPalette.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    // MARK: - Charts

    private var chartCard: some View {
        StrandCard {
            VStack(alignment: .leading, spacing: 14) {
                readout
                Chart {
                    selectionRule
                    ForEach(days) { d in
                        if let b = d.burned, let x = Self.date(d.day) {
                            BarMark(x: .value("Day", x, unit: .day), y: .value("kcal", b))
                                .foregroundStyle(by: .value("Series", String(localized: "Burned")))
                                .position(by: .value("Series", String(localized: "Burned")))
                        }
                        if let i = d.intake, let x = Self.date(d.day) {
                            BarMark(x: .value("Day", x, unit: .day), y: .value("kcal", i))
                                .foregroundStyle(by: .value("Series", String(localized: "Eaten")))
                                .position(by: .value("Series", String(localized: "Eaten")))
                        }
                    }
                }
                .chartForegroundStyleScale([String(localized: "Burned"): Self.burnedColor,
                                            String(localized: "Eaten"): Self.intakeColor])
                .chartLegend(position: .top, alignment: .leading)
                .energyInteraction(selection: $selectedDate, scrollX: $scrollX, visibleDays: visibleDays)
                .frame(height: 200)

                Text("Net per day")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
                Chart {
                    selectionRule
                    RuleMark(y: .value("Zero", 0))
                        .foregroundStyle(StrandPalette.textTertiary)
                    ForEach(days) { d in
                        if let n = d.net, let x = Self.date(d.day) {
                            BarMark(x: .value("Day", x, unit: .day), y: .value("kcal", n))
                                .foregroundStyle(Self.netColor(n))
                                .opacity(d.day == today ? 0.45 : 1)   // in progress
                        }
                    }
                }
                .energyInteraction(selection: $selectedDate, scrollX: $scrollX, visibleDays: visibleDays)
                .frame(height: 150)
            }
        }
    }

    @ChartContentBuilder private var selectionRule: some ChartContent {
        if let sel = selectedDate {
            RuleMark(x: .value("Day", sel, unit: .day))
                .foregroundStyle(StrandPalette.textTertiary.opacity(0.35))
        }
    }

    /// The values behind the tapped (or latest) day.
    private var readout: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(readoutDay.flatMap { Self.date($0.day) }
                    .map { $0.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated)) } ?? "—")
                .font(StrandFont.headline)
                .foregroundStyle(StrandPalette.textPrimary)
            HStack(alignment: .top, spacing: 18) {
                stat(String(localized: "Burned"), readoutDay?.burned, Self.burnedColor)
                stat(String(localized: "Eaten"), readoutDay?.intake, Self.intakeColor)
                stat(String(localized: "Net"), readoutDay?.net,
                     readoutDay?.net.map(Self.netColor) ?? StrandPalette.textTertiary, signed: true)
            }
        }
    }

    private func stat(_ label: String, _ value: Double?, _ color: Color, signed: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label.uppercased())
                .font(StrandFont.overline)
                .foregroundStyle(StrandPalette.textTertiary)
            Text(value.map { signed ? Self.signed($0) : "\(Int($0.rounded()))" } ?? "—")
                .font(StrandFont.number(20))
                .foregroundStyle(value == nil ? StrandPalette.textTertiary : color)
        }
    }

    // MARK: - Data

    private func reload() async {
        let span = range.rawValue
        let now = Date()
        today = Repository.dayString(now)
        let from = Repository.dayString(now.addingTimeInterval(-Double(span - 1) * 86_400))
        days = await repo.energyDays(from: from, to: today, lookback: span + 1)
        selectedDate = nil
        // Open on the most recent window; earlier days are a swipe to the left.
        if let last = days.last.flatMap({ Self.date($0.day) }) {
            scrollX = last.addingTimeInterval(-Double(visibleDays - 1) * 86_400)
        }
    }

    // ≤ 0 is "not a surplus", so an exactly balanced day reads as on-target.
    private static func netColor(_ net: Double) -> Color {
        net > 0 ? StrandPalette.statusCritical : StrandPalette.statusPositive
    }

    private static func signed(_ v: Double) -> String {
        let n = Int(v.rounded())
        return n > 0 ? "+\(n)" : "\(n)"
    }

    private static func kgText(_ kg: Double) -> String {
        let s = String(format: "%.2f", abs(kg))
        return (kg > 0 ? "+" : kg < 0 ? "−" : "") + s + " kg"
    }

    private static let dayParser: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    private static func date(_ day: String) -> Date? { dayParser.date(from: day) }
}

extension Repository {
    /// Burned vs eaten per day — the single read every energy-balance surface uses, so two of them can
    /// never disagree. Burned is the imported WHOOP export's day total where it exists,
    /// else NOOP's HR estimate (`exploreSeries` layering); never Apple Health active energy.
    func energyDays(from: String, to: String, lookback: Int) async -> [EnergyDay] {
        async let burned = exploreSeries(key: "energy_kcal", source: "my-whoop", days: lookback)
        async let intake = series(key: "calories_in", source: "apple-health", days: lookback)
        async let csvIntake = series(key: "calories_in", source: "nutrition-csv", days: lookback)
        return EnergyBalance.days(burned: await burned, intake: await intake, fallbackIntake: await csvIntake,
                                  from: from, to: to)
    }
}

private extension View {
    /// Tap-to-inspect plus horizontal scrolling, shared by both charts so they move together.
    /// The APIs need iOS 17 / macOS 14; the macOS 13 build keeps a static chart.
    @ViewBuilder
    func energyInteraction(selection: Binding<Date?>, scrollX: Binding<Date>, visibleDays: Int) -> some View {
        if #available(iOS 17, macOS 14, *) {
            self.chartXSelection(value: selection)
                .chartScrollableAxes(.horizontal)
                .chartXVisibleDomain(length: Double(visibleDays) * 86_400)
                .chartScrollPosition(x: scrollX)
        } else {
            self
        }
    }
}
