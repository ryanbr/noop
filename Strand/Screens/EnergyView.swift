import Charts
import StrandAnalytics
import StrandDesign
import SwiftUI

/// Calories burned (NOOP's whole-day HR estimate) vs. calories eaten (Apple Health / nutrition
/// import) per day, the net between them, and the body-mass change that net implies over the period.
/// Loss reads green, gain red.
struct EnergyView: View {
    @EnvironmentObject var repo: Repository
    #if os(iOS)
    // Injected at StrandiOSApp root, so it reaches every pushed screen.
    @EnvironmentObject private var health: HealthKitBridge
    #endif

    @State private var range: ExploreRange = .week
    /// The whole 90-day window, loaded once; `days` slices it so switching range is instant.
    @State private var allDays: [EnergyDay] = []
    @State private var today = ""
    @State private var loaded = false
    @State private var refreshing = false

    private static let ranges: [ExploreRange] = [.week, .twoWeeks, .month, .quarter]
    private static let windowDays = 90
    fileprivate static let burnedColor = StrandPalette.metricAmber
    fileprivate static let intakeColor = StrandPalette.metricCyan
    /// Days on screen at once; longer ranges scroll horizontally instead of squeezing every bar in.
    private var visibleDays: Int { min(range.rawValue, 14) }

    private var days: [EnergyDay] { Array(allDays.suffix(range.rawValue)) }
    private var summary: EnergySummary { EnergyBalance.summary(days, excluding: today) }
    private var pastDayCount: Int { days.filter { $0.day != today }.count }
    private var hasIntake: Bool { days.contains { $0.intake != nil } }

    var body: some View {
        ScreenScaffold(title: "Energy",
                       subtitle: "Calories eaten against calories burned.",
                       onRefresh: { await refresh() },
                       topBackground: liquidScaffoldSky(),
                       trailing: { refreshButton }) {
            VStack(alignment: .leading, spacing: NoopMetrics.sectionGap) {
                SegmentedPillControl(Self.ranges, selection: $range, adaptsToAvailableWidth: true) { $0.label }
                if loaded {
                    outcomeCard
                    if hasIntake {
                        EnergyCharts(days: days, today: today, visibleDays: visibleDays)
                            .id(range)   // a new range re-opens on the most recent window
                    } else {
                        Text("No calories eaten in this range yet. Log food in an app that writes Dietary Energy to Apple Health, then pull to refresh.")
                            .font(StrandFont.subhead)
                            .foregroundStyle(StrandPalette.textSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                } else {
                    loadingCard
                    loadingCard
                }
                Text("Weight change uses 7,700 kcal ≈ 1 kg of body fat, a rough rule of thumb. Burned is NOOP's estimate from heart rate while the strap was connected. Only days with both burned and eaten count; today is left out until it ends.")
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .task { await reload() }
    }

    private var refreshButton: some View {
        Group {
            if refreshing {
                ProgressView().controlSize(.small)
            } else {
                Button { Task { await refresh() } } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(StrandFont.headline)
                        .foregroundStyle(StrandPalette.accent)
                }
                .buttonStyle(.plain)
            }
        }
        .accessibilityLabel("Refresh")
        .disabled(refreshing)
    }

    private var loadingCard: some View {
        StrandCard {
            ProgressView()
                .tint(StrandPalette.accent)
                .frame(maxWidth: .infinity, minHeight: 120)
        }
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

    // MARK: - Data

    /// Loads the full window once; range changes only re-slice it.
    private func reload() async {
        let now = Date()
        today = Repository.dayString(now)
        let from = Repository.dayString(now.addingTimeInterval(-Double(Self.windowDays - 1) * 86_400))
        allDays = await repo.energyDays(from: from, to: today, lookback: Self.windowDays + 1)
        loaded = true
    }

    /// Fetch fresh data (Apple Health on iOS, then the store), then reload.
    private func refresh() async {
        guard !refreshing else { return }
        refreshing = true
        #if os(iOS)
        if health.auth == .authorized { await health.sync(days: 7) }
        #endif
        await repo.refresh()
        await reload()
        refreshing = false
    }

    // ≤ 0 is "not a surplus", so an exactly balanced day reads as on-target.
    fileprivate static func netColor(_ net: Double) -> Color {
        net > 0 ? StrandPalette.statusCritical : StrandPalette.statusPositive
    }

    fileprivate static func signed(_ v: Double) -> String {
        let n = Int(v.rounded())
        return n > 0 ? "+\(n)" : "\(n)"
    }

    private static func kgText(_ kg: Double) -> String {
        let s = String(format: "%.2f", abs(kg))
        return (kg > 0 ? "+" : kg < 0 ? "−" : "") + s + " kg"
    }

    fileprivate static let dayParser: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    fileprivate static func date(_ day: String) -> Date? { dayParser.date(from: day) }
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

/// The two charts, split out so scrolling and tap-selection re-render only this view, not the whole screen.
private struct EnergyCharts: View {
    private struct Point: Identifiable {
        let day: EnergyDay
        let date: Date
        var id: String { day.day }
    }

    private let points: [Point]
    private let today: String
    private let visibleDays: Int
    @State private var selectedDate: Date?
    @State private var scrollX: Date   // only drives the iOS 17 / macOS 14 scroll binding

    init(days: [EnergyDay], today: String, visibleDays: Int) {
        // Parse each day once, not once per mark per render.
        let pts = days.compactMap { d in EnergyView.date(d.day).map { Point(day: d, date: $0) } }
        points = pts
        self.today = today
        self.visibleDays = visibleDays
        _scrollX = State(initialValue: Self.initialX(pts, visibleDays))
    }

    /// Open on the most recent window; earlier days are a swipe to the left.
    private static func initialX(_ points: [Point], _ visibleDays: Int) -> Date {
        (points.last?.date ?? Date()).addingTimeInterval(-Double(visibleDays - 1) * 86_400)
    }

    /// The tapped day, else the latest day with any value.
    private var readoutPoint: Point? {
        if let sel = selectedDate.map(Repository.dayString), let p = points.first(where: { $0.day.day == sel }) { return p }
        return points.last { $0.day.burned != nil || $0.day.intake != nil }
    }

    var body: some View {
        StrandCard {
            VStack(alignment: .leading, spacing: 14) {
                readout
                Chart {
                    selectionRule
                    ForEach(points) { p in
                        if let b = p.day.burned {
                            BarMark(x: .value("Day", p.date, unit: .day), y: .value("kcal", b))
                                .foregroundStyle(by: .value("Series", String(localized: "Burned")))
                                .position(by: .value("Series", String(localized: "Burned")))
                        }
                        if let i = p.day.intake {
                            BarMark(x: .value("Day", p.date, unit: .day), y: .value("kcal", i))
                                .foregroundStyle(by: .value("Series", String(localized: "Eaten")))
                                .position(by: .value("Series", String(localized: "Eaten")))
                        }
                    }
                }
                .chartForegroundStyleScale([String(localized: "Burned"): EnergyView.burnedColor,
                                            String(localized: "Eaten"): EnergyView.intakeColor])
                .chartLegend(position: .top, alignment: .leading)
                .energyInteraction(selection: $selectedDate, scrollX: $scrollX,
                                   initialX: Self.initialX(points, visibleDays), visibleDays: visibleDays)
                .frame(height: 200)

                Text("Net per day")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
                Chart {
                    selectionRule
                    RuleMark(y: .value("Zero", 0))
                        .foregroundStyle(StrandPalette.textTertiary)
                    ForEach(points) { p in
                        if let n = p.day.net {
                            BarMark(x: .value("Day", p.date, unit: .day), y: .value("kcal", n))
                                .foregroundStyle(EnergyView.netColor(n))
                                .opacity(p.day.day == today ? 0.45 : 1)   // in progress
                        }
                    }
                }
                .energyInteraction(selection: $selectedDate, scrollX: $scrollX,
                                   initialX: Self.initialX(points, visibleDays), visibleDays: visibleDays)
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
        let day = readoutPoint?.day
        return VStack(alignment: .leading, spacing: 8) {
            Text(readoutPoint.map { $0.date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated)) } ?? "—")
                .font(StrandFont.headline)
                .foregroundStyle(StrandPalette.textPrimary)
            HStack(alignment: .top, spacing: 18) {
                stat(String(localized: "Burned"), day?.burned, EnergyView.burnedColor)
                stat(String(localized: "Eaten"), day?.intake, EnergyView.intakeColor)
                stat(String(localized: "Net"), day?.net,
                     day?.net.map(EnergyView.netColor) ?? StrandPalette.textTertiary, signed: true)
            }
        }
    }

    private func stat(_ label: String, _ value: Double?, _ color: Color, signed: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label.uppercased())
                .font(StrandFont.overline)
                .foregroundStyle(StrandPalette.textTertiary)
            Text(value.map { signed ? EnergyView.signed($0) : "\(Int($0.rounded()))" } ?? "—")
                .font(StrandFont.number(20))
                .foregroundStyle(value == nil ? StrandPalette.textTertiary : color)
        }
    }
}

private extension View {
    /// Tap-to-inspect plus horizontal scrolling, shared by both charts.
    /// Selection/scroll need iOS 17 / macOS 14; `initialX` (no per-frame state write) needs iOS 18 / macOS 15,
    /// older systems fall back to the scroll-position binding; macOS 13 keeps a static chart.
    @ViewBuilder
    func energyInteraction(selection: Binding<Date?>, scrollX: Binding<Date>, initialX: Date,
                           visibleDays: Int) -> some View {
        if #available(iOS 18, macOS 15, *) {
            self.chartXSelection(value: selection)
                .chartScrollableAxes(.horizontal)
                .chartXVisibleDomain(length: Double(visibleDays) * 86_400)
                .chartScrollPosition(initialX: initialX)
        } else if #available(iOS 17, macOS 14, *) {
            self.chartXSelection(value: selection)
                .chartScrollableAxes(.horizontal)
                .chartXVisibleDomain(length: Double(visibleDays) * 86_400)
                .chartScrollPosition(x: scrollX)
        } else {
            self
        }
    }
}
