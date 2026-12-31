import WidgetKit
import SwiftUI
import ActivityKit
import StrandDesign

/// Live Activity for an active live-HR session — shown on the Lock Screen and in the Dynamic Island.
struct NOOPLiveActivity: Widget {
    /// The heart rate to draw: none once iOS has marked the banner stale. Each push is fresh for 30 s
    /// (`LiveActivityController.staleAfter`) and NOOP re-pushes a steady number well inside that, so a stale banner
    /// means the readings stopped — the strap off the wrist, or out of reach — even while NOOP itself is asleep and
    /// cannot say so: iOS redraws the banner at the stale date on its own.
    static func shownBpm(_ context: ActivityViewContext<NOOPActivityAttributes>) -> Int? {
        context.isStale ? nil : context.state.bpm
    }

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: NOOPActivityAttributes.self) { context in
            Group {
                if let workout = context.state.workout {
                    TrainingBanner(workout: workout, bpm: Self.shownBpm(context), stale: context.isStale)
                } else {
                    restingBanner(context)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .activityBackgroundTint(StrandPalette.surfaceBase)
            .activitySystemActionForegroundColor(StrandPalette.textPrimary)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label(Self.shownBpm(context).map(String.init) ?? "–", systemImage: "heart.fill")
                        .font(.headline.monospacedDigit())
                        .foregroundStyle(StrandPalette.metricRose)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if let workout = context.state.workout {
                        TrainingClock(workout: workout)
                            .font(.headline.monospacedDigit())
                            .frame(width: 92, alignment: .trailing)
                    } else {
                        HStack(spacing: 10) {
                            if let r = context.state.recovery { statColumn(label: "Charge", value: "\(r)%") }
                            if let e = context.state.effort { statColumn(label: "Effort", value: "\(e)") }
                        }
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    if let workout = context.state.workout {
                        TrainingDetails(workout: workout, stale: context.isStale)
                    } else {
                        Text(context.attributes.title).font(.caption).foregroundStyle(.secondary)
                    }
                }
            } compactLeading: {
                if let workout = context.state.workout {
                    TrainingClock(workout: workout)
                        .font(.caption2.monospacedDigit().bold())
                        .frame(width: 49)
                } else {
                    Image(systemName: "heart.fill").foregroundStyle(StrandPalette.statusCritical)
                }
            } compactTrailing: {
                HStack(spacing: 2) {
                    Image(systemName: "heart.fill").font(.caption2)
                    Text(Self.shownBpm(context).map(String.init) ?? "–").monospacedDigit()
                }
                .foregroundStyle(StrandPalette.metricRose)
            } minimal: {
                if let workout = context.state.workout {
                    Image(systemName: workout.pausedAt == nil ? "figure.run" : "pause.fill")
                        .foregroundStyle(StrandPalette.accent)
                } else {
                    Image(systemName: "heart.fill").foregroundStyle(StrandPalette.statusCritical)
                }
            }
        }
    }

    private func restingBanner(_ context: ActivityViewContext<NOOPActivityAttributes>) -> some View {
        // Lock Screen / banner presentation.
        HStack(spacing: 14) {
            Image(systemName: "waveform.path.ecg")
                .font(.title2)
                .foregroundStyle(StrandPalette.statusCritical)
            VStack(alignment: .leading, spacing: 2) {
                Text(context.attributes.title)
                    .font(.caption).foregroundStyle(StrandPalette.textSecondary)
                Text("\(Self.shownBpm(context).map(String.init) ?? "–") bpm")
                    .font(.system(size: 26, weight: .bold, design: .rounded))
                    .foregroundStyle(StrandPalette.textPrimary)
            }
            Spacer()
            // Charge + Effort (#446) on the banner, mirroring the Dynamic Island expanded stats.
            HStack(spacing: 12) {
                if let r = context.state.recovery {
                    bannerStat(label: "Charge", value: "\(r)%")
                }
                if let e = context.state.effort {
                    bannerStat(label: "Effort", value: "\(e)")
                }
            }
        }
    }
}

/// Lock-Screen banner stat column (label over value). File-scope because the `ActivityConfiguration`
/// content closure isn't a method of `NOOPLiveActivity`.
///
/// #759 - the label and value are CENTRE-aligned so each value sits directly under its own label. The
/// old `.trailing` alignment right-pinned both to the column's edge: when the value was narrower than
/// the label (e.g. "12" under "Effort") it drifted to the label's right edge instead of under it, which
/// read as "the number doesn't line up with its label". `fixedSize` stops either line truncating so the
/// pairing is never clipped at narrow widths.
@ViewBuilder
private func bannerStat(label: String, value: String) -> some View {
    VStack(alignment: .center, spacing: 2) {
        Text(label).font(.caption2).foregroundStyle(StrandPalette.textSecondary)
        Text(value).font(.headline).foregroundStyle(StrandPalette.textPrimary)
    }
    .multilineTextAlignment(.center)
    .fixedSize()
}

/// Dynamic Island expanded-region stat column (label over value). File-scope for the same reason as
/// `bannerStat`. #759 - centre-aligned + `fixedSize` for the same value-under-its-label fix as the banner.
@ViewBuilder
private func statColumn(label: String, value: String) -> some View {
    VStack(alignment: .center, spacing: 1) {
        Text(label).font(.caption2).foregroundStyle(.secondary)
        Text(value).font(.headline)
    }
    .multilineTextAlignment(.center)
    .fixedSize()
}
