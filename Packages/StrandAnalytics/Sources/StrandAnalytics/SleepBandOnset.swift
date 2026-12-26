import Foundation
import WhoopProtocol

// SleepBandOnset.swift — "Use the strap's sleep onset" (Refs #271).
//
// THE PROBLEM. A night is opened when the wrist goes still, so quiet time awake in bed can be staged as
// sleep. A WHOOP 5/MG banks its own per-second state (`sleepStateSample`: 0 wake, 1 still, 2 asleep,
// 3 up), which this post-pass consults for the stretch BEFORE sleep onset only.
//
// THE RULE, on the session's 30 s epoch grid (epoch i = [start + 30i, start + 30(i + 1))):
//   - an epoch's state is its LAST sample; an epoch without a sample of its own is unknown (nothing is
//     carried forward);
//   - the strap onset is the first epoch that starts `persistentEpochs` consecutive asleep epochs
//     (10 min, latency to persistent sleep);
//   - before that onset, time staged as non-wake becomes "wake" only where the strap has its own sample
//     in the epoch and that sample is not "asleep".
// Unknown epochs, epochs the strap scored asleep, everything from the onset on and the session bounds are
// left alone. No onset, or no band state at all (a WHOOP 4.0 banks none), returns the input unchanged.
//
// Default-off `Experimental` toggle (`PuffinExperiment.bandSleepOnsetEnabled`). Not validated against
// held-out nights. Device-provided hypnograms never go through it. Kotlin twin: `SleepBandOnset`.
public enum SleepBandOnset {

    /// The `sleepStateSample` code for "asleep".
    public static let asleepState = 2

    /// Epoch length of the grid the rule is evaluated on.
    public static let epochSeconds = 30

    /// Consecutive asleep epochs that make an onset: 10 min of persistent sleep.
    public static let persistentEpochs = 20

    // MARK: - Public entry points

    /// The core pass over `segments` of the session `[start, end)`. Segments are cut at exact grid edges
    /// (V2 boundaries sit on wall-clock 30 s edges, not necessarily on this grid) and never resampled.
    /// Returns `segments` itself when nothing is reclassified.
    public static func refine(_ segments: [StageSegment], start: Int, end: Int,
                              bandSleepState: [(ts: Int, state: Int)]) -> [StageSegment] {
        guard end > start, !segments.isEmpty, !bandSleepState.isEmpty else { return segments }
        let states = epochStates(start: start, end: end, bandSleepState: bandSleepState)
        guard let onset = onsetEpoch(states) else { return segments }
        let onsetTs = start + onset * epochSeconds

        var out: [StageSegment] = []
        out.reserveCapacity(segments.count)
        var changed = false
        for seg in segments {
            var cursor = seg.start
            while cursor < seg.end {
                var next = seg.end
                var stage = seg.stage
                if cursor < start {
                    next = min(seg.end, start)
                } else if cursor < onsetTs {
                    let i = (cursor - start) / epochSeconds
                    next = min(seg.end, start + (i + 1) * epochSeconds)
                    if let state = states[i], state != asleepState, !SleepStageVocabulary.isWake(stage) {
                        stage = "wake"
                        changed = true
                    }
                }
                // Merge only up to the onset, so every segment after it is carried over as it came.
                if let last = out.last, last.stage == stage, last.end == cursor, cursor <= onsetTs {
                    out[out.count - 1].end = next
                } else {
                    out.append(StageSegment(start: cursor, end: next, stage: stage))
                }
                cursor = next
            }
        }
        return changed ? out : segments
    }

    /// Toggle-shaped convenience: `enabled = false` is a guaranteed passthrough.
    public static func apply(_ segments: [StageSegment], start: Int, end: Int,
                             bandSleepState: [(ts: Int, state: Int)], enabled: Bool) -> [StageSegment] {
        enabled ? refine(segments, start: start, end: end, bandSleepState: bandSleepState) : segments
    }

    /// Session-level convenience: refines `session.stages` and recomputes `efficiency`. Bounds,
    /// `restingHR`, `avgHRV` and `hrOnly` are carried over unchanged.
    public static func refine(_ session: SleepSession,
                              bandSleepState: [(ts: Int, state: Int)]) -> SleepSession {
        let newStages = refine(session.stages, start: session.start, end: session.end,
                               bandSleepState: bandSleepState)
        guard newStages != session.stages else { return session }
        let newEfficiency = SleepStager.efficiency(start: session.start, end: session.end, stages: newStages)
        return SleepSession(start: session.start, end: session.end, efficiency: newEfficiency,
                            stages: newStages, restingHR: session.restingHR, avgHRV: session.avgHRV,
                            hrOnly: session.hrOnly)
    }

    // MARK: - Grid

    /// Per-epoch band state over `[start, end)`: the latest sample inside each epoch (the later row wins a
    /// shared second), nil for an epoch without one.
    static func epochStates(start: Int, end: Int, bandSleepState: [(ts: Int, state: Int)]) -> [Int?] {
        guard end > start else { return [] }
        let count = (end - start + epochSeconds - 1) / epochSeconds
        var states = [Int?](repeating: nil, count: count)
        var latest = [Int](repeating: Int.min, count: count)
        for sample in bandSleepState where sample.ts >= start && sample.ts < end {
            let i = (sample.ts - start) / epochSeconds
            if sample.ts >= latest[i] {
                latest[i] = sample.ts
                states[i] = sample.state
            }
        }
        return states
    }

    /// Index of the first epoch that starts `persistentEpochs` consecutive asleep epochs, or nil.
    static func onsetEpoch(_ states: [Int?]) -> Int? {
        var run = 0
        for (i, state) in states.enumerated() {
            run = state == asleepState ? run + 1 : 0
            if run == persistentEpochs { return i - persistentEpochs + 1 }
        }
        return nil
    }
}
