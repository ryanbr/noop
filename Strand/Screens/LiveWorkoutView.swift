import SwiftUI
import StrandDesign
import StrandAnalytics
import WhoopStore

/// Live workout mode (#238) — the in-exercise screen: a big live heart rate, the current HR zone,
/// elapsed time, and live effort building, all from the SAME live feed and scorers the rest of the
/// app uses (no invented numbers). Presented while a manual workout is active, entered from the
/// Start-workout control on Live. End stops the workout and dismisses.
///
/// Live HR is the smoothed `AppModel.bpm`; the zone is derived from the user's HR-max via the shared
/// `HRZones` model; elapsed time ticks from the workout's start (a TimelineView, no manual Timer);
/// effort is the running `ActiveWorkout.liveStrain` (StrainScorer over the captured window).
struct LiveWorkoutView: View {
    @EnvironmentObject private var model: AppModel
    // PERF (scroll/recompose): this screen deliberately does NOT observe `LiveState` directly. A connected
    // strap publishes `LiveState` ~1 Hz (HR + each R-R packet, plus sensor frames), and an
    // `@EnvironmentObject live` here would invalidate the WHOLE body on every tick — the HR hero, effort
    // gauge, zone rail and stats grid all re-evaluate even though they read from `model` (smoothed bpm +
    // scorers), not `live`. The only region that genuinely needs `live` is the additive sensor readout
    // (speed / cadence / power), so it's extracted into the small `SensorRowIfPresent` leaf below that
    // owns its OWN `@EnvironmentObject live`. A sensor/R-R packet now re-renders just that row, not the
    // hero. (`model.live` is its own ObservableObject, so the leaf's `live` is the one that sees the
    // @Published changes — exactly as the parent's direct observation did before.)
    let onClose: () -> Void

    /// Effort display scale (#268) — routes the live Effort read-out through the shared helper so it
    /// matches every other surface. Display-only; the captured value stays stored 0–100.
    @AppStorage(UnitPrefs.effortScaleKey) private var effortScaleRaw = EffortScale.hundred.rawValue
    private var effortScale: EffortScale { UnitPrefs.resolveEffortScale(effortScaleRaw) }

    /// Keep the screen awake while recording (#703). Opt-in, default off; the toggle lives in Settings.
    /// Read here so we can hold the idle timer off only while this in-exercise screen is up and release it
    /// the moment it leaves, which is exactly the bounded usage Apple asks for. iOS-only (no-op on Mac).
    @AppStorage("workoutKeepScreenOn") private var keepScreenOn = false

    /// Guards the destructive End action behind a confirm (#517) — a stray tap on the compact exit
    /// control must not end the workout instantly with no way back.
    @State private var showEndConfirm = false
    @State private var showDeleteConfirm = false

    private var zoneSet: HRZoneSet { model.profile.hrZoneSet }
    private func currentRate(at now: Date) -> Int? {
        guard let session = model.activeWorkout, !session.isPaused else { return nil }
        return WorkoutSignals.heartRate(model.bpm, sample: session.samples.last?.ts, now: now)
    }

    private func zone(for rate: Int?) -> Int {
        rate.map { zoneSet.zoneNumber(forBPM: Double($0)) } ?? 0
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: NoopMetrics.sectionSpacing) {
                let cards: [AnyView] = [
                    AnyView(header),
                    AnyView(timeBlock),
                    AnyView(TimelineView(.periodic(from: .now, by: 1)) { context in
                        heartRateBlock(rate: currentRate(at: context.date))
                    }),
                    AnyView(DistancePaceRowIfPresent(recorder: model.gpsRecorder)),
                    AnyView(effortGauge),
                    AnyView(TimelineView(.periodic(from: .now, by: 1)) { context in
                        if let rate = currentRate(at: context.date) {
                            zoneSection(zone: zone(for: rate))
                        }
                    }),
                    AnyView(statsGrid),
                ]
                ForEach(Array(cards.enumerated()), id: \.offset) { index, card in
                    card.staggeredAppear(index: index)
                }
                // Live-observing leaf: renders the sensor row (and its entrance stagger) only when a
                // standard fitness sensor is feeding metrics, refreshing on its own packets without
                // re-rendering the HR hero / effort gauge above (scroll-stutter isolation).
                SensorRowIfPresent()
            }
            .screenPadding()
            .padding(.vertical, NoopMetrics.space6)
            .padding(.bottom, NoopMetrics.space8)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        #if os(iOS)
        // #697/#horizontal-swipe parity, see ScreenScaffold. This is the full-screen in-exercise
        // tracker, up for the whole workout, so worth the same defensive fix.
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        #endif
        // Floating end / elapsed / sport-type controls sit in the bottom safe area so the scroll
        // content never owns the chrome and the timer can stay screen-centered.
        .safeAreaInset(edge: .bottom, spacing: 0) {
            bottomControlRow
        }
        // A scenic Effort-tinted backdrop behind the whole in-exercise screen, fading to the base — the
        // live workout reads as an Effort-world hero, not a flat panel.
        .background {
            ScenicHeroBackground(domain: .effort)
                .ignoresSafeArea()
        }
        // If the workout ended elsewhere (process restart cleared it), close the screen.
        .onChangeCompat(of: model.activeWorkout == nil) { gone in if gone { onClose() } }
        // AppModel holds the stream for the whole workout, even when this sheet is dismissed.
        .onAppear {
            // Hold the display awake for the session only if the user opted in (#703).
            if keepScreenOn { ScreenIdle.keepAwake(true) }
        }
        .onDisappear {
            // Always release on the way out so the system idle timer resumes. Even if the toggle was
            // flipped off mid-workout, this clears any hold we placed.
            ScreenIdle.keepAwake(false)
        }
        // Confirm before ending (#517): ending still requires an explicit confirm so a stray tap on the
        // compact exit control cannot discard the in-progress recording with no way back.
        .alert("End this workout?",
               isPresented: $showEndConfirm) {
            Button("Cancel", role: .cancel) { }
            Button("End", role: .destructive) {
                model.endWorkout()
                onClose()
            }
        } message: {
            if let workout = model.activeWorkout, AppModel.isTooShortToSave(elapsedSeconds: workout.elapsed()) {
                Text(String(localized: "Under one minute. Ending now will discard this workout.", table: "Pulse"))
            } else if (model.activeWorkout?.samples.count ?? 0) < 2 && !model.hasActiveWorkoutRoute {
                Text(String(localized: "No usable heart rate or route yet. Ending now will discard this workout.", table: "Pulse"))
            } else {
                Text("This stops recording and saves what's captured so far. It can't be resumed.")
            }
        }
        .confirmationDialog("Delete", isPresented: $showDeleteConfirm,
                            titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                model.discardWorkout()
                onClose()
            }
            Button("Cancel", role: .cancel) { }
        }
    }

    private var header: some View {
        HStack(alignment: .center) {
            HStack(spacing: NoopMetrics.space1) {
                Circle()
                    .fill(StrandPalette.metricRose)
                    .frame(width: 7, height: 7)
                Group {
                    if model.activeWorkout?.isPaused == true { Text("Paused") }
                    else { Text("Recording workout") }
                }
                .textCase(.uppercase)
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.metricRose)
            }
            .padding(.horizontal, NoopMetrics.space2)
            .padding(.vertical, NoopMetrics.space1)
            .background(NoopPanelSurface(tint: StrandPalette.metricRose, cornerRadius: 14))
            .clipShape(Capsule())
            Spacer(minLength: 0)
            Menu {
                Button(String(localized: "No time target", table: "Pulse")) {
                    model.workoutGoalMinutes = nil
                }
                ForEach([10, 15, 20, 30, 45, 60, 90, 120], id: \.self) { minutes in
                    Button("\(minutes) min") { model.workoutGoalMinutes = minutes }
                }
            } label: {
                Label(model.workoutGoalMinutes.map { "\($0) min" } ?? String(localized: "Goal", table: "Pulse"),
                      systemImage: "target")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.accent)
                    .frame(minHeight: 44)
            }
        }
    }

    /// Centered elapsed-time stack — same TimelineView source as before; card chrome removed so
    /// TIME sits as a free hero metric above heart rate.
    private var timeBlock: some View {
        Group {
            if let workout = model.activeWorkout {
                VStack(spacing: NoopMetrics.space1) {
                    Text("TIME")
                        .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                        .foregroundStyle(StrandPalette.textSecondary)
                    TimelineView(.periodic(from: .now, by: 1)) { _ in
                        VStack(spacing: NoopMetrics.space2) {
                            Text(Self.elapsed(seconds: workout.elapsed()))
                                .font(StrandFont.number(56)).monospacedDigit()
                                .foregroundStyle(StrandPalette.textPrimary)
                                .contentTransition(.numericText())
                            if let minutes = model.workoutGoalMinutes {
                                ProgressView(value: min(1, workout.elapsed() / Double(minutes * 60)))
                                    .tint(StrandPalette.accent)
                                    .accessibilityLabel(Text(String(localized: "Goal", table: "Pulse")))
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    /// Centered live HR stack — bpm unit sits under the value; the zone capsule moved to `zoneSection`.
    private func heartRateBlock(rate: Int?) -> some View {
        let zone = zone(for: rate)
        let tint = zone >= 1 ? StrandPalette.hrZoneColor(zone) : StrandPalette.effortColor
        return VStack(spacing: NoopMetrics.space1) {
            Text("HEART RATE")
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.textSecondary)
            if let bpm = rate {
                CountUpText(value: Double(bpm),
                            format: { "\(Int($0.rounded()))" },
                            font: StrandFont.rounded(72, weight: .semibold),
                            color: tint)
            } else {
                Text("—")
                    .font(StrandFont.rounded(72, weight: .semibold))
                    .foregroundStyle(tint)
            }
            if rate != nil {
                Text("bpm")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
            } else if model.activeWorkout?.isPaused != true {
                Label(String(localized: "Waiting for heart rate", table: "Pulse"), systemImage: "heart.slash")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
            }
        }
        .frame(maxWidth: .infinity)
    }

    /// Centered Effort stack — same `liveStrain` / Effort-scale conversion and `StrainGauge` intensity
    /// label as before. Card chrome and side-by-side layout removed so the value sits as a free hero
    /// metric between heart rate and the zone rail. Display-only; captured value stays 0–100.
    private var effortGauge: some View {
        let strain = model.activeWorkout?.liveStrain ?? 0
        let displayEffort = UnitFormatter.effortValue(strain, scale: effortScale)
        let maxValue = effortScale == .whoop ? 21.0 : 100.0
        let fraction = min(max(displayEffort / maxValue, 0), 1)
        // VoiceOver needs the selected scale maximum (0–21 / 0–100) even though the visible denominator
        // was removed from the glanceable layout. Reuse the same localized "of %@" caption as Today /
        // Week-in-review, and format the spoken value like the on-screen CountUpText.
        let valueText = effortScale == .whoop
            ? String(format: "%.1f", displayEffort)
            : "\(Int(displayEffort.rounded()))"
        let scaleCaption = String(localized: "of \(UnitFormatter.effortScaleMax(effortScale))")
        let effortAccessibilityLabel = "\(String(localized: "Effort")) \(valueText) \(scaleCaption)"
        return VStack(spacing: NoopMetrics.space1) {
            CountUpText(value: displayEffort,
                        format: { value in
                            effortScale == .whoop
                                ? String(format: "%.1f", value)
                                : "\(Int(value.rounded()))"
                        },
                        font: StrandFont.rounded(56, weight: .semibold),
                        color: StrandPalette.textPrimary)
            .accessibilityLabel(effortAccessibilityLabel)
            .accessibilityValue(Text(StrainGauge.stateLabel(forFraction: fraction)))

            Text("EFFORT BUILDING")
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.effortColor)
            Text(StrainGauge.stateLabel(forFraction: fraction))
                .font(StrandFont.captionNumber)
                .foregroundStyle(StrandPalette.textSecondary)
        }
        .frame(maxWidth: .infinity)
    }

    /// Zone status capsule + rail + caption — same zone derivation and copy; capsule sits on the
    /// HR ZONE header row instead of beside the heart-rate value.
    private func zoneSection(zone: Int) -> some View {
        let tint = zone >= 1 ? StrandPalette.hrZoneColor(zone) : StrandPalette.effortColor
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("HR ZONE")
                    .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                    .foregroundStyle(StrandPalette.textSecondary)
                Spacer()
                Text(zone >= 1 ? "Zone \(zone) · \(Self.zoneName(zone))" : "Below Zone 1")
                    .font(StrandFont.captionNumber)
                    .foregroundStyle(tint)
                    .multilineTextAlignment(.trailing)
                    .padding(.horizontal, NoopMetrics.space2)
                    .padding(.vertical, NoopMetrics.space1)
                    .background(tint.opacity(0.12), in: Capsule())
            }
            HStack(spacing: 6) {
                ForEach(1...5, id: \.self) { z in
                    let active = z == zone
                    let color = StrandPalette.hrZoneColor(z)
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(active ? color : color.opacity(0.18))
                        .frame(height: active ? 44 : 34)
                        .overlay(
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .strokeBorder(active ? color : StrandPalette.hairline, lineWidth: 1)
                        )
                        .overlay(
                            Text("Z\(z)")
                                .font(StrandFont.captionNumber)
                                .foregroundStyle(active ? StrandPalette.surfaceBase : StrandPalette.textTertiary)
                        )
                }
            }
            if let band = zoneSet.zones.first(where: { $0.number == zone }) {
                Text("Zone \(zone): \(Int(band.lower))-\(Int(band.upper)) bpm (\(Int(band.lowerPct * 100))-\(Int(band.upperPct * 100))% max HR)")
                    .font(StrandFont.footnote).foregroundStyle(StrandPalette.textTertiary)
            } else {
                Text("Warming up. Keep moving to climb into Zone 1.")
                    .font(StrandFont.footnote).foregroundStyle(StrandPalette.textTertiary)
            }
        }
    }

    private var statsGrid: some View {
        let w = model.activeWorkout
        return NoopCard(padding: NoopMetrics.cardInnerPadding) {
            HStack(spacing: 0) {
                stat(String(localized: "AVG"), (w?.avgHr ?? 0) > 0 ? "\(w!.avgHr)" : "—",
                     tint: (w?.avgHr ?? 0) > 0 ? StrandPalette.metricRose : StrandPalette.textPrimary)
                statDivider
                stat(String(localized: "PEAK"), (w?.peakHr ?? 0) > 0 ? "\(w!.peakHr)" : "—",
                     tint: (w?.peakHr ?? 0) > 0 ? StrandPalette.metricRose : StrandPalette.textPrimary)
                statDivider
                stat(String(localized: "EFFORT"), UnitFormatter.effortDisplay(w?.liveStrain ?? 0, scale: effortScale),
                     tint: StrandPalette.strainColor(w?.liveStrain ?? 0))
            }
        }
    }

    private func stat(_ title: String, _ value: String, tint: Color = StrandPalette.textPrimary) -> some View {
        VStack(spacing: NoopMetrics.space1) {
            Text(title)
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.textSecondary)
            Text(value)
                .font(StrandFont.number(28))
                .foregroundStyle(tint)
                .lineLimit(1).minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity)
    }

    private var statDivider: some View {
        Rectangle()
            .fill(StrandPalette.hairline)
            .frame(width: 1, height: 48)
    }

    // MARK: - Bottom floating controls

    /// Diameter shared by every Liquid Glass circle in the bottom capsule, so the row reads as one
    /// set of controls rather than a mix of sizes.
    ///
    /// It used to justify itself as keeping "the centered timer optically balanced against equal side
    /// chrome". The side chrome has not been equal since #1533 put two circles on the left and one on
    /// the right, and the timer is no longer centred against them — see `bottomControlRow`.
    private static let bottomControlDiameter: CGFloat = 56
    /// Tight inset so the glass circles nest into the capsule ends (stopwatch-bar proportions).
    private static let bottomBarInset: CGFloat = 4

    /// One shared dark floating capsule: discard · pause · elapsed · end.
    ///
    /// Laid out in ONE HStack, so the timer and the controls cannot overlap. #1068 built this as a
    /// ZStack with the timer centred independently — deliberately, "so uneven label widths cannot pull
    /// the time off-center" — and that held while the bar carried one circle per side. #1533 added the
    /// discard and pause controls to the left group, and a centred 40pt timer then began where two
    /// 56pt circles plus their spacing end: `0:02` merely touched the pause button, and anything wider
    /// went under it. A field report of "two timers" was this one half-occluded, read as a duplicate of
    /// the big TIME readout above. `.allowsHitTesting(false)` on the timer was already a tell that it
    /// sat beneath something tappable.
    ///
    /// The trade is deliberate: the timer now sits centred in the space the buttons leave rather than
    /// in the bar, so it reads slightly right of true centre because the left chrome is heavier. That
    /// is the cost of the layout being unable to collide at all. The buttons keep the positions they
    /// have shipped with — moving pause to the right would centre the timer better and would also move
    /// a control under the thumb of everyone already using this screen, which is a worse trade than an
    /// off-centre clock.
    ///
    /// It can still run out of ROOM, and the arithmetic is tighter than it looks: three 56pt circles
    /// and their gaps leave the timer roughly 161pt on a 393pt screen, against about 144pt for a
    /// `1:30:00` at 40pt monospaced. On a 375pt device, or at a larger Dynamic Type, that does not fit,
    /// so the timer scales rather than overflowing the capsule. The alternative considered — padding
    /// the timer clear of the widest group to keep true centring — left it barely 105pt and would have
    /// truncated the same clock outright.
    private var bottomControlRow: some View {
        HStack(spacing: NoopMetrics.space2) {
            deleteWorkoutGlassButton
            pauseWorkoutGlassButton
            Spacer(minLength: NoopMetrics.space2)
            bottomElapsedTimer
                .allowsHitTesting(false)
                // Scaling down is the honest failure when the room runs out: truncating a clock to
                // "1:30:0" would be worse than a smaller one. Same idiom the rest of this file uses.
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                // NO layoutPriority here, deliberately. Raising the timer's priority sizes it BEFORE
                // the three circles, and those are fixed 56pt frames — inflexible, so when the space
                // runs out they do not shrink, they clip. That inverts which element gives way: a
                // half-drawn pause button is worse than a smaller clock, and a clipped control is the
                // failure this whole change exists to remove. At equal priority the inflexible frames
                // are satisfied first and the Text scales into what is left, which is the order wanted.
            Spacer(minLength: NoopMetrics.space2)
            endWorkoutGlassButton
        }
        .padding(Self.bottomBarInset)
        .background {
            NoopPanelSurface(cornerRadius: NoopVisualStyle.pillRadius, elevated: true)
        }
        .padding(.horizontal, NoopMetrics.space4)
        .padding(.top, NoopMetrics.space2)
        .padding(.bottom, NoopMetrics.space3)
    }

    /// Same `activeWorkout.start` + `TimelineView` source as the hero TIME block — plain primary text,
    /// no card / glass / capsule behind it (the shared bar owns the surface).
    private var bottomElapsedTimer: some View {
        Group {
            if let workout = model.activeWorkout {
                TimelineView(.periodic(from: .now, by: 1)) { _ in
                    Text(Self.elapsed(seconds: workout.elapsed()))
                        .font(StrandFont.number(40)).monospacedDigit()
                        .foregroundStyle(StrandPalette.textPrimary)
                        .contentTransition(.numericText())
                }
                .accessibilityLabel(Text("Elapsed time"))
                .accessibilityValue(Text(Self.elapsed(seconds: workout.elapsed())))
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var endWorkoutGlassButton: some View {
        Button { showEndConfirm = true } label: {
            Image(systemName: "xmark")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(StrandPalette.textPrimary)
                .frame(width: Self.bottomControlDiameter, height: Self.bottomControlDiameter)
                .contentShape(Circle())
        }
        .nativeLiquidGlassWorkoutControl()
        .accessibilityLabel(Text("End workout"))
        .accessibilityHint(Text("Stops recording and saves what's captured so far"))
    }

    private var pauseWorkoutGlassButton: some View {
        let paused = model.activeWorkout?.isPaused == true
        return Button { model.toggleWorkoutPause() } label: {
            Image(systemName: paused ? "play.fill" : "pause.fill")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(StrandPalette.textPrimary)
                .frame(width: Self.bottomControlDiameter, height: Self.bottomControlDiameter)
                .contentShape(Circle())
        }
        .nativeLiquidGlassWorkoutControl()
        .accessibilityLabel(Text(paused ? "Resume" : "Pause"))
    }

    private var deleteWorkoutGlassButton: some View {
        Button { showDeleteConfirm = true } label: {
            Image(systemName: "trash")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(StrandPalette.statusCritical)
                .frame(width: Self.bottomControlDiameter, height: Self.bottomControlDiameter)
                .contentShape(Circle())
        }
        .nativeLiquidGlassWorkoutControl()
        .accessibilityLabel(Text("Delete"))
    }

    // MARK: - Helpers

    /// Delegates to the shared clock. This carried its own `%d:%02d` with NO hour roll-over, so a
    /// 90-minute session read "90:00" here while Android's live workout screen read "1:30:00" — and,
    /// after the card fix, while the iOS card that opens THIS screen read "1:30:00" too. The math was
    /// already pause-aware (`workout.elapsed()`); only the formatting was the odd one out.
    private static func elapsed(seconds: TimeInterval) -> String {
        ActiveWorkoutClock.clock(Int(seconds))
    }

    private static func zoneName(_ zone: Int) -> String {
        switch zone {
        case 1: return String(localized: "Recovery")
        case 2: return String(localized: "Fat burn")
        case 3: return String(localized: "Aerobic")
        case 4: return String(localized: "Threshold")
        case 5: return String(localized: "Maximum")
        default: return ""
        }
    }
}

// MARK: - Native Liquid Glass workout controls

private extension View {
    /// Platform-owned circular chrome for the live-workout bottom controls. iOS 26 uses the interactive
    /// Liquid Glass button material; macOS and older iOS keep the same circular geometry with the
    /// same native-system material fallback the Home header buttons already use.
    @ViewBuilder
    func nativeLiquidGlassWorkoutControl() -> some View {
        self.nativeLiquidGlassButtonChrome(controlSize: .large) {
            self
                .buttonStyle(LiquidPressStyle())
                .background(.ultraThinMaterial, in: Circle())
                .overlay(Circle().strokeBorder(.white.opacity(0.16), lineWidth: 0.8))
        }
    }
}

// MARK: - Live-observing leaf (scroll-stutter isolation)

/// Additive readout for a connected standard fitness sensor (a footpod / bike speed-cadence sensor /
/// power meter) feeding RSC/CSC/CPS ALONGSIDE heart rate. Only the fields the sensor actually sent
/// render — each metric is dropped when its value is absent, and the WHOLE block (panel + entrance stagger)
/// is hidden when nothing is present (`live.hasSensorMetrics`), so a plain HR-only workout looks exactly
/// as before. Speed follows the exercise-distance preference; cadence stays per-minute and power in watts.
/// Tinted with the Effort world so it reads as part of the hero, not a competing accent. Nothing
/// here touches HR / zone / effort.
///
/// This is a standalone leaf that owns its OWN `@EnvironmentObject live` (the parent `LiveWorkoutView`
/// no longer observes `LiveState`), so an incoming sensor / R-R packet re-renders only this row, not the
/// HR hero / effort gauge / zone rail above. The gate, layout and `staggeredAppear(index: 5)` are
/// preserved verbatim (index bumped to 7 — 6 after the glanceable layout split TIME / HR / Effort / zone
/// into separate stagger slots, then 7 after the live distance/pace card #1195 took the slot before it),
/// so the rendered output matches the previous inline code.
private struct SensorRowIfPresent: View {
    @EnvironmentObject private var live: LiveState
    @AppStorage(UnitPrefs.systemKey) private var unitSystemRaw = UnitSystem.metric.rawValue
    @AppStorage(UnitPrefs.distanceSystemKey) private var distanceSystemRaw = ""
    private var distanceUnitSystem: UnitSystem {
        UnitPrefs.resolveDistance(
            system: UnitSystem(rawValue: unitSystemRaw) ?? .metric,
            override: distanceSystemRaw)
    }

    var body: some View {
        if live.hasSensorMetrics {
            let speed = UnitFormatter.speedFromKilometersPerHour(
                live.sensorSpeedKmh, system: distanceUnitSystem)
            let cadence = LiveState.formatCadence(live.sensorCadence)
            let power = LiveState.formatPowerWatts(live.sensorPowerWatts)
            NoopCard(padding: NoopMetrics.cardInnerPadding, tint: StrandPalette.effortColor) {
                VStack(alignment: .leading, spacing: NoopMetrics.space3) {
                    Text("SENSOR")
                        .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                        .foregroundStyle(StrandPalette.textSecondary)
                    HStack(spacing: NoopMetrics.gap) {
                        if let speed { stat(String(localized: "SPEED"), speed, tint: StrandPalette.effortColor) }
                        if let cadence { stat(String(localized: "CADENCE"), "\(cadence)/min", tint: StrandPalette.effortColor) }
                        if let power { stat(String(localized: "POWER"), "\(power) W", tint: StrandPalette.effortColor) }
                    }
                }
            }
            .staggeredAppear(index: 7)
        }
    }

    /// Compact sensor value used inside this leaf's shared panel, keeping its high-frequency updates
    /// isolated from the rest of the workout screen.
    private func stat(_ title: String, _ value: String, tint: Color = StrandPalette.textPrimary) -> some View {
        VStack(alignment: .leading, spacing: NoopMetrics.space1) {
            Text(title)
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.textSecondary)
            Text(value)
                .font(StrandFont.number(26))
                .foregroundStyle(tint)
                .lineLimit(1).minimumScaleFactor(0.6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// GPS updates invalidate this card independently of the heart rate and clock.
private struct DistancePaceRowIfPresent: View {
    @ObservedObject var recorder: GpsWorkoutRecorder
    @AppStorage(UnitPrefs.systemKey) private var unitSystemRaw = UnitSystem.metric.rawValue
    @AppStorage(UnitPrefs.distanceSystemKey) private var distanceSystemRaw = ""
    private var distanceUnitSystem: UnitSystem {
        UnitPrefs.resolveDistance(
            system: UnitSystem(rawValue: unitSystemRaw) ?? .metric,
            override: distanceSystemRaw)
    }

    var body: some View {
        if recorder.isRecording {
            NoopCard(padding: NoopMetrics.cardInnerPadding, tint: StrandPalette.effortColor) {
                VStack(spacing: NoopMetrics.space3) {
                    statusRow
                    if recorder.pointCount >= 2 {
                        HStack(spacing: 0) {
                            stat(String(localized: "Distance").uppercased(),
                                 UnitFormatter.distanceFromMeters(recorder.distanceM, system: distanceUnitSystem))
                            statDivider
                            TimelineView(.periodic(from: .now, by: 2)) { context in
                                stat(String(localized: "Speed", table: "Pulse").uppercased(),
                                     UnitFormatter.speedFromKilometersPerHour(
                                        recorder.speedKmh(at: context.date), system: distanceUnitSystem) ?? "—")
                            }
                            statDivider
                            stat(String(localized: "Pace").uppercased(),
                                 UnitFormatter.paceFromSecPerKm(recorder.paceSecPerKm, system: distanceUnitSystem))
                        }
                        #if os(iOS)
                        if showRoute {
                            LiveRoutePreview(points: recorder.previewPoints)
                                .equatable()
                                .frame(height: 182)
                                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                                .allowsHitTesting(false)
                                .accessibilityLabel(Text(String(localized: "Recorded route", table: "Pulse")))
                        }
                        #endif
                    }
                }
            }
        }
    }

    @State private var showRoute = true

    private var statusRow: some View {
        HStack(spacing: NoopMetrics.space2) {
            TimelineView(.periodic(from: .now, by: 5)) { context in
                status(at: context.date)
            }
            Spacer(minLength: 0)
            #if os(iOS)
            if recorder.pointCount >= 2 {
                Button {
                    showRoute.toggle()
                } label: {
                    Label(showRoute ? String(localized: "Hide map", table: "Pulse")
                                    : String(localized: "Show map", table: "Pulse"),
                          systemImage: showRoute ? "eye.slash" : "map")
                }
                .buttonStyle(.borderless)
                .foregroundStyle(StrandPalette.accent)
            }
            #endif
        }
        .font(StrandFont.caption)
    }

    @ViewBuilder private func status(at now: Date) -> some View {
        if recorder.accessDenied {
            Label(String(localized: "GPS denied · Check Settings", table: "Pulse"), systemImage: "location.slash")
                .foregroundStyle(StrandPalette.metricRose)
        } else if recorder.approximateLocation {
            Label(String(localized: "Enable Precise Location", table: "Pulse"), systemImage: "location.circle")
                .foregroundStyle(StrandPalette.effortColor)
        } else if let last = recorder.lastAcceptedMs {
            // A stationary phone may have no recent fix because of the 5 m distance filter.
            let recent = now.timeIntervalSince1970 - Double(last) / 1000 <= 30
            Label(recent ? String(localized: "GPS fix", table: "Pulse")
                         : String(localized: "No recent GPS point", table: "Pulse"),
                  systemImage: recent ? "location.fill" : "location")
                .foregroundStyle(recent ? StrandPalette.statusPositive : StrandPalette.textSecondary)
        } else {
            Label(String(localized: "Waiting for GPS", table: "Pulse"), systemImage: "scope")
                .foregroundStyle(StrandPalette.textSecondary)
        }
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(spacing: NoopMetrics.space1) {
            Text(title)
                .font(StrandFont.overline).tracking(StrandFont.overlineTracking)
                .foregroundStyle(StrandPalette.textSecondary)
            Text(value)
                .font(StrandFont.number(28))
                .foregroundStyle(StrandPalette.effortColor)
                .lineLimit(1).minimumScaleFactor(0.5)
        }
        .frame(maxWidth: .infinity)
    }

    private var statDivider: some View {
        Rectangle().fill(StrandPalette.hairline).frame(width: 1, height: 48)
    }
}

#if os(iOS)
/// Reuse the saved-route renderer. A clock tick must not reframe the map.
private struct LiveRoutePreview: View, Equatable {
    let points: [RouteMath.LatLng]
    var body: some View { WorkoutRouteMap(points: points) }
}
#endif
