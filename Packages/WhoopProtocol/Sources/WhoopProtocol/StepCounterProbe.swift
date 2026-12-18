/// #2945: WHOOP 4.0 v24 frame offset 92 is a cumulative u32 motion counter (unknown units). Instrumentation only:
/// callers log/store the result behind a default-off flag and never show it as steps. Against
/// hand-counted walks it read ~21% high and counted arm shaking, so `scale` is a per-user knob
/// (e.g. 624/755 ≈ 0.83) until the field is understood. Kotlin twin: com.noop.protocol (not yet written).
public enum StepCounterProbe {
    /// Frame offset of the counter in a v24 record.
    public static let frameOffset = 92
    /// Above this many counts per minute a delta is treated as a reset or a misread, not walking.
    public static let maxPerMinute = 250.0

    /// Raw counter from a v24 frame, or nil when the frame is too short.
    public static func raw(_ frame: [UInt8]) -> UInt32? {
        guard frame.count >= frameOffset + 4 else { return nil }
        return (0..<4).reduce(UInt32(0)) { $0 | UInt32(frame[frameOffset + $1]) << (8 * UInt32($1)) }
    }

    /// Scaled steps between two readings, or nil when the pair is invalid (counter went backwards,
    /// rate above `maxPerMinute`, or non-positive interval). nil means: fall back to StepsEstimateEngine.
    public static func delta(previous: UInt32, current: UInt32, seconds: Double,
                             scale: Double = 1.0) -> Double? {
        guard seconds > 0, current >= previous else { return nil }
        let d = Double(current - previous)
        guard d / (seconds / 60) <= maxPerMinute else { return nil }
        return d * scale
    }
}
