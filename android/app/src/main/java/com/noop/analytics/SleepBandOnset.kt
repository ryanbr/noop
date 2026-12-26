package com.noop.analytics

/**
 * "Use the strap's sleep onset" (Refs #271). Kotlin twin of the Swift `SleepBandOnset`.
 *
 * THE PROBLEM. A night is opened when the wrist goes still, so quiet time awake in bed can be staged as
 * sleep. A WHOOP 5/MG banks its own per-second state (`sleepStateSample`: 0 wake, 1 still, 2 asleep,
 * 3 up), which this post-pass consults for the stretch BEFORE sleep onset only.
 *
 * THE RULE, on the session's 30 s epoch grid (epoch i = [start + 30i, start + 30(i + 1))):
 *  - an epoch's state is its LAST sample; an epoch without a sample of its own is unknown (nothing is
 *    carried forward);
 *  - the strap onset is the first epoch that starts [PERSISTENT_EPOCHS] consecutive asleep epochs
 *    (10 min, latency to persistent sleep);
 *  - before that onset, time staged as non-wake becomes "wake" only where the strap has its own sample
 *    in the epoch and that sample is not "asleep".
 * Unknown epochs, epochs the strap scored asleep, everything from the onset on and the session bounds are
 * left alone. No onset, or no band state at all (a WHOOP 4.0 banks none), returns the input unchanged.
 *
 * Default-off Experimental toggle ([com.noop.ble.PuffinExperiment.bandSleepOnset]). Not validated against
 * held-out nights. Device-provided hypnograms never go through it.
 */
object SleepBandOnset {

    /** The `sleepStateSample` code for "asleep". */
    const val ASLEEP_STATE: Int = 2

    /** Epoch length of the grid the rule is evaluated on. */
    const val EPOCH_SECONDS: Long = 30L

    /** Consecutive asleep epochs that make an onset: 10 min of persistent sleep. */
    const val PERSISTENT_EPOCHS: Int = 20

    // ── Public entry points ──────────────────────────────────────────────────

    /**
     * The core pass over [segments] of the session `[start, end)`. Segments are cut at exact grid edges
     * (V2 boundaries sit on wall-clock 30 s edges, not necessarily on this grid) and never resampled.
     * Returns [segments] itself when nothing is reclassified.
     * Swift twin: `SleepBandOnset.refine(_:start:end:bandSleepState:)`.
     */
    fun refine(
        segments: List<StageSegment>,
        start: Long,
        end: Long,
        bandSleepState: List<Pair<Long, Int>>,
    ): List<StageSegment> {
        if (end <= start || segments.isEmpty() || bandSleepState.isEmpty()) return segments
        val states = epochStates(start, end, bandSleepState)
        val onset = onsetEpoch(states) ?: return segments
        val onsetTs = start + onset * EPOCH_SECONDS

        val out = ArrayList<StageSegment>(segments.size)
        var changed = false
        for (seg in segments) {
            var cursor = seg.start
            while (cursor < seg.end) {
                var next = seg.end
                var stage = seg.stage
                if (cursor < start) {
                    next = minOf(seg.end, start)
                } else if (cursor < onsetTs) {
                    val i = ((cursor - start) / EPOCH_SECONDS).toInt()
                    next = minOf(seg.end, start + (i + 1) * EPOCH_SECONDS)
                    val state = states[i]
                    if (state != null && state != ASLEEP_STATE && !SleepStageVocabulary.isWake(stage)) {
                        stage = "wake"
                        changed = true
                    }
                }
                // Merge only up to the onset, so every segment after it is carried over as it came.
                val last = out.lastOrNull()
                if (last != null && last.stage == stage && last.end == cursor && cursor <= onsetTs) {
                    out[out.size - 1] = StageSegment(last.start, next, stage)
                } else {
                    out.add(StageSegment(cursor, next, stage))
                }
                cursor = next
            }
        }
        return if (changed) out else segments
    }

    /**
     * Toggle-shaped convenience: `enabled = false` is a guaranteed passthrough.
     * Swift twin: `SleepBandOnset.apply(_:start:end:bandSleepState:enabled:)`.
     */
    fun apply(
        segments: List<StageSegment>,
        start: Long,
        end: Long,
        bandSleepState: List<Pair<Long, Int>>,
        enabled: Boolean,
    ): List<StageSegment> = if (enabled) refine(segments, start, end, bandSleepState) else segments

    /**
     * Session-level convenience: refines `session.stages` and recomputes `efficiency`. Bounds,
     * `restingHR`, `avgHRV` and `hrOnly` are carried over unchanged.
     * Swift twin: `SleepBandOnset.refine(_:bandSleepState:)`.
     */
    fun refine(session: DetectedSleep, bandSleepState: List<Pair<Long, Int>>): DetectedSleep {
        val newStages = refine(session.stages, session.start, session.end, bandSleepState)
        if (newStages == session.stages) return session
        val newEfficiency = SleepStager.efficiency(session.start, session.end, newStages)
        return session.copy(stages = newStages, efficiency = newEfficiency)
    }

    // ── Grid ─────────────────────────────────────────────────────────────────

    /**
     * Per-epoch band state over `[start, end)`: the latest sample inside each epoch (the later row wins a
     * shared second), null for an epoch without one.
     * Swift twin: `SleepBandOnset.epochStates`.
     */
    internal fun epochStates(start: Long, end: Long, bandSleepState: List<Pair<Long, Int>>): List<Int?> {
        if (end <= start) return emptyList()
        val count = ((end - start + EPOCH_SECONDS - 1) / EPOCH_SECONDS).toInt()
        val states = MutableList<Int?>(count) { null }
        val latest = LongArray(count) { Long.MIN_VALUE }
        for ((ts, state) in bandSleepState) {
            if (ts < start || ts >= end) continue
            val i = ((ts - start) / EPOCH_SECONDS).toInt()
            if (ts >= latest[i]) {
                latest[i] = ts
                states[i] = state
            }
        }
        return states
    }

    /**
     * Index of the first epoch that starts [PERSISTENT_EPOCHS] consecutive asleep epochs, or null.
     * Swift twin: `SleepBandOnset.onsetEpoch`.
     */
    internal fun onsetEpoch(states: List<Int?>): Int? {
        var run = 0
        for ((i, state) in states.withIndex()) {
            run = if (state == ASLEEP_STATE) run + 1 else 0
            if (run == PERSISTENT_EPOCHS) return i - PERSISTENT_EPOCHS + 1
        }
        return null
    }
}
