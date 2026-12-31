import SwiftUI
import Foundation
import StrandDesign

/// The system draws elapsed seconds even while iOS suspends the host app.
/// The origin moves forward by completed pauses. An open pause uses frozen text.
struct TrainingClock: View {
    let workout: NOOPActivityAttributes.Workout

    var body: some View {
        Group {
            if let stop = workout.pausedAt {
                let elapsed = max(0, Int(stop.timeIntervalSince(workout.timerOrigin)))
                Text(elapsed < 3600
                     ? String(format: "%d:%02d", elapsed / 60, elapsed % 60)
                     : String(format: "%d:%02d:%02d", elapsed / 3600, elapsed / 60 % 60, elapsed % 60))
            } else {
                Text(workout.timerOrigin, style: .timer)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .multilineTextAlignment(.trailing)
        .foregroundStyle(workout.pausedAt == nil ? StrandPalette.accent : StrandPalette.effortColor)
    }
}

struct TrainingBanner: View {
    let workout: NOOPActivityAttributes.Workout
    let bpm: Int?
    let stale: Bool

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: workout.pausedAt == nil ? "heart.fill" : "pause.fill")
                    .font(.subheadline)
                    .foregroundStyle(StrandPalette.metricRose)
                Text(bpm.map(String.init) ?? "–")
                    .font(StrandFont.number(26)).monospacedDigit()
                Text("bpm").font(.caption).foregroundStyle(StrandPalette.textSecondary)
                Spacer(minLength: 4)
                TrainingClock(workout: workout)
                    .font(StrandFont.number(26)).monospacedDigit()
            }
            TrainingDetails(workout: workout, stale: stale)
        }
        .foregroundStyle(StrandPalette.textPrimary)
    }
}

struct TrainingDetails: View {
    let workout: NOOPActivityAttributes.Workout
    let stale: Bool

    var body: some View {
        VStack(spacing: 7) {
            HStack(spacing: 6) {
                Text(workout.sport)
                    .font(.caption.bold()).lineLimit(1)
                if workout.pausedAt != nil {
                    Text("Pause").foregroundStyle(StrandPalette.effortColor)
                } else if stale {
                    Image(systemName: "antenna.radiowaves.left.and.right.slash")
                } else if let zone = workout.zone, zone > 0 {
                    Text("Z\(zone)").foregroundStyle(StrandPalette.hrZoneColor(zone))
                }
                Spacer(minLength: 4)
                if let minutes = workout.targetMinutes {
                    Label("\(minutes) min", systemImage: "target")
                }
            }
            .font(.caption)
            if let minutes = workout.targetMinutes, minutes > 0 {
                let duration = Double(minutes) * 60
                if let stop = workout.pausedAt {
                    ProgressView(value: min(1, max(0, stop.timeIntervalSince(workout.timerOrigin) / duration)))
                        .tint(StrandPalette.effortColor)
                } else {
                    ProgressView(timerInterval: workout.timerOrigin...workout.timerOrigin.addingTimeInterval(duration),
                                 countsDown: false) {
                        EmptyView()
                    } currentValueLabel: {
                        EmptyView()
                    }
                    .tint(StrandPalette.accent)
                }
            }
            if let distance = workout.distance {
                HStack(spacing: 6) {
                    metric("location.fill", distance)
                    metric("speedometer", stale ? nil : workout.speed)
                    metric("stopwatch", workout.pace)
                }
            } else if let effort = workout.effortText {
                HStack {
                    Label("Effort", systemImage: "bolt.fill")
                    Spacer()
                    Text(effort).monospacedDigit()
                }
                .font(.subheadline.bold()).foregroundStyle(StrandPalette.effortColor)
            }
        }
    }

    private func metric(_ symbol: String, _ value: String?) -> some View {
        HStack(spacing: 3) {
            Image(systemName: symbol).font(.caption2).foregroundStyle(StrandPalette.accent)
            Text(value ?? "–")
                .font(.caption.bold().monospacedDigit())
                .lineLimit(1).minimumScaleFactor(0.68)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}
