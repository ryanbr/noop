#if os(iOS)
import SwiftUI
import StrandDesign

/// Progress and target share the same 0…100 storage axis. UnitFormatter
/// performs the optional conversion only when drawing the numbers.
struct PulseDial: View {
    let title: String
    let value: Double?
    let text: String
    let color: Color
    let metric: String
    let guide: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            NavigationLink(value: TabRoute.metric(metric)) {
                ZStack {
                    Circle().fill(
                        LinearGradient(colors: [color.opacity(0.10), StrandPalette.surfaceBase.opacity(0.44)],
                                       startPoint: .top, endPoint: .bottom))
                    Circle().strokeBorder(StrandPalette.hairlineStrong, lineWidth: 6)
                    if let progress = PulseProgress.fraction(value), progress > 0 {
                        Circle().inset(by: 3)
                            .trim(from: 0, to: CGFloat(progress))
                            .stroke(AngularGradient(colors: [color.opacity(0.58), color, color],
                                                    center: .center),
                                    style: StrokeStyle(lineWidth: 6, lineCap: .round))
                            .rotationEffect(.degrees(-90))
                            .shadow(color: color.opacity(0.32), radius: 5)
                            .animation(reduceMotion ? nil : .easeInOut(duration: 0.35), value: progress)
                    }
                    Circle().strokeBorder(color.opacity(0.16), lineWidth: 1).padding(10)
                    Text(verbatim: text)
                        .font(StrandFont.rounded(26)).minimumScaleFactor(0.5).lineLimit(1)
                        .foregroundStyle(StrandPalette.textPrimary)
                        .padding(.horizontal, 12)
                }
                .aspectRatio(1, contentMode: .fit)
                .frame(maxWidth: 126)
                .contentShape(Circle())
            }
            .buttonStyle(LiquidPressStyle())
            .accessibilityLabel(Text(title + ", " + (value == nil ? String(localized: "no data yet") : text)))
            Button(action: guide) {
                Text(title.uppercased(with: AppLanguage.activeLocale))
                    .font(StrandFont.overline).tracking(0.7)
                    .foregroundStyle(color)
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(Text(String(localized: "How the score works", table: "Pulse")))
        }
        .frame(maxWidth: .infinity)
    }
}

/// A shortcut to a real reading. Never turns a missing measurement into a normal result.
struct PulseMetricLink: View {
    let title: String
    let value: String
    let icon: String
    let color: Color
    let route: TabRoute
    let opacity: Double

    var body: some View {
        NavigationLink(value: route) {
            VStack(alignment: .leading, spacing: 9) {
                HStack(spacing: 6) {
                    Image(systemName: icon).foregroundStyle(color)
                    Text(title).font(StrandFont.caption.weight(.semibold))
                        .lineLimit(1).minimumScaleFactor(0.68)
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(StrandFont.overline)
                        .foregroundStyle(StrandPalette.textTertiary)
                }
                Text(verbatim: value).font(StrandFont.number(21)).lineLimit(1).minimumScaleFactor(0.65)
            }
            .foregroundStyle(StrandPalette.textPrimary)
            .padding(13)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(NoopPanelSurface(tint: color, cornerRadius: 16, surfaceOpacity: opacity))
        }
        .buttonStyle(LiquidPressStyle())
    }
}

struct PulseEventRow: View {
    let title: String
    let detail: String
    let icon: String
    let tint: Color
    let value: String

    var body: some View {
        HStack(spacing: 11) {
            Image(systemName: icon)
                .font(StrandFont.headline)
                .frame(width: 42, height: 42)
                .foregroundStyle(tint)
                .background(tint.opacity(0.17), in: RoundedRectangle(cornerRadius: 12))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: title).font(StrandFont.subhead.weight(.semibold))
                Text(verbatim: detail).font(StrandFont.caption)
                    .foregroundStyle(StrandPalette.textSecondary)
            }
            Spacer(minLength: 3)
            Text(verbatim: value).font(StrandFont.number(16)).foregroundStyle(tint)
                .lineLimit(1).minimumScaleFactor(0.7)
            Image(systemName: "chevron.right")
                .font(StrandFont.overline)
                .foregroundStyle(StrandPalette.textTertiary)
        }
        .foregroundStyle(StrandPalette.textPrimary)
        .padding(.vertical, 11)
        .padding(.horizontal, 13)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

struct PulseEffortPlan: View {
    let band: ClosedRange<Int>
    let strain: Double?
    let scale: EffortScale
    let opacity: Double

    private var range: String {
        let limits = PulseProgress.targetLabels(band, on21: scale == .whoop)
        return "\(limits.lowerBound)–\(limits.upperBound)"
    }

    var body: some View {
        NavigationLink(value: TabRoute.coupled) {
            VStack(alignment: .leading, spacing: 13) {
                HStack {
                    Label(String(localized: "Target effort", table: "Pulse"), systemImage: "target")
                        .font(StrandFont.subhead.weight(.semibold))
                    Spacer()
                    Text(verbatim: range).font(StrandFont.rounded(18))
                        .foregroundStyle(StrandPalette.effortColor)
                    Image(systemName: "chevron.right").font(StrandFont.overline)
                }
                GeometryReader { geo in
                    let available = max(0, geo.size.width - 10)
                    let lower = CGFloat(band.lowerBound) / 21
                    let width = CGFloat(band.upperBound - band.lowerBound) / 21
                    ZStack(alignment: .leading) {
                        Capsule().fill(StrandPalette.hairlineStrong).frame(height: 5)
                        Capsule().fill(StrandPalette.effortColor.opacity(0.48))
                            .frame(width: available * width, height: 12).offset(x: 5 + available * lower)
                        if let progress = PulseProgress.fraction(strain) {
                            Circle().fill(StrandPalette.textPrimary).frame(width: 10, height: 10)
                                .offset(x: available * CGFloat(progress))
                        }
                    }
                    .frame(height: 14)
                }
                .frame(height: 14)
                .accessibilityHidden(true)
                HStack {
                    Text(strain.map { UnitFormatter.effortDisplay($0, scale: scale) } ?? "—")
                    Spacer()
                    Text(scale == .whoop ? "21" : "100")
                }
                .font(StrandFont.caption).foregroundStyle(StrandPalette.textSecondary)
            }
            .padding(15)
            .foregroundStyle(StrandPalette.textPrimary)
            .background(NoopPanelSurface(tint: StrandPalette.effortColor, cornerRadius: 16, surfaceOpacity: opacity))
        }
        .buttonStyle(LiquidPressStyle())
    }
}
#endif
