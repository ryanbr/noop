import Foundation

// Decoders: pure per-tag byte->value decoders (OURA_PROTOCOL.md s6). Each returns nil on a
// malformed/short record (honest-data invariant): NEVER a guessed value. Body offsets in the spec are
// relative to the start of the RECORD (offset 6 = first body byte); the parsed OuraRecord already
// stripped the 6-byte header, so here `body[0]` == spec offset 6.
//
// FOOTGUN WATCH (per the brief + OURA_PROTOCOL.md s6 risks):
//   - 0x7B SpO2 is BIG-endian (the lone exception to the LE default).
//   - 0x6E reads IBIs in REVERSE byte order.
//   - 0x80 / 0x60 are bit-packed across byte boundaries.
//   - live-HR IBI uses a 12-bit LE-ish nibble at subBody[5..6]: ((b6 & 0x0F) << 8) | b5.
//
// Platform-pure value types. All facts cited tersely per OURA_PROTOCOL.md s6.

public enum OuraDecoders {

    /// #1284: minimum length (in code bytes; 1 byte = 4 epochs = 16 min) of a TRAILING run of `0xFF` for
    /// `decodeSleepPhase` to treat it as unwritten flash pad rather than continuous `awake`. Conservative
    /// (a real end-of-page wake block shorter than this is left intact); tunable as hardware captures pin
    /// the true padding lengths. 6 bytes = 24 min; the measured pads ran 9-10 bytes (36-40 min).
    public static let minTrailingUnwritten = 6

    // MARK: - Little-endian helpers (body offset == spec offset - 6)

    @inline(__always) static func u16le(_ b: [UInt8], _ i: Int) -> Int {
        Int(b[i]) | (Int(b[i + 1]) << 8)
    }
    @inline(__always) static func u16be(_ b: [UInt8], _ i: Int) -> Int {
        (Int(b[i]) << 8) | Int(b[i + 1])
    }
    @inline(__always) static func i16le(_ b: [UInt8], _ i: Int) -> Int {
        Int(Int16(bitPattern: UInt16(b[i]) | (UInt16(b[i + 1]) << 8)))
    }
    @inline(__always) static func u24le(_ b: [UInt8], _ i: Int) -> Int {
        Int(b[i]) | (Int(b[i + 1]) << 8) | (Int(b[i + 2]) << 16)
    }
    @inline(__always) static func u32le(_ b: [UInt8], _ i: Int) -> Int {
        Int(b[i]) | (Int(b[i + 1]) << 8) | (Int(b[i + 2]) << 16) | (Int(b[i + 3]) << 24)
    }

    // MARK: - GetProductInfo reply (serial / hardware pages; s4.1 / s7.3)

    /// Decode a GetProductInfo reply body (the serial page `18 03 08 00 10` or the hardware page
    /// `18 03 18 00 10`, both answered under outer op 0x19). On-device capture 2026-07-24 (Gen3): the body is
    /// `byte0 = 0x00 status/OK, then a NUL-terminated ASCII string, NUL-padded` — e.g. serial "2H3B2405003655"
    /// or hardware id "BLB_03". Returns the trimmed ASCII string, or nil for an empty/non-printable body.
    public static func productInfoString(_ body: [UInt8]) -> String? {
        guard body.count > 1 else { return nil }
        let ascii = body.dropFirst().prefix(while: { $0 != 0x00 })
        guard !ascii.isEmpty, ascii.allSatisfy({ (0x20...0x7e).contains($0) }) else { return nil }
        return String(bytes: ascii, encoding: .ascii)
    }

    // MARK: - Live-HR realtime push (0x2F sub-op 0x28; s5.6)

    /// Decode a live-HR push body (the bytes AFTER `2f 0f 28`). Per OURA_PROTOCOL.md s5.6 the wire
    /// frame is `2f 0f 28 02 XX 02 00 00 IBI_L IBI_H 00 00 00 00 YY ZZ 7f`. The spec lists the IBI at
    /// frame bytes 8-9; once the transport strips the 3-byte `2f 0f 28` prefix those indices shift down
    /// by 3, so within this subBody the IBI sits at subBody[5..6] as a 12-bit value:
    /// ((b6 & 0x0F) << 8) | b5; bpm = round(60000 / ibi). Returns nil on a short body or a
    /// zero/implausible IBI.
    ///
    /// `ringTimestamp` is supplied by the caller (the push is not a TLV record; the driver stamps it
    /// with the live ring time). Example subBody[5..6] = `01 04` -> ibi 1025 ms -> ~59 bpm.
    public static func decodeLiveHRPush(_ body: [UInt8], ringTimestamp: UInt32) -> OuraHR? {
        guard body.count >= 7 else { return nil }
        let ibi = ((Int(body[6]) & 0x0F) << 8) | Int(body[5])
        guard ibi > 0 else { return nil }
        let bpm = Int((60000.0 / Double(ibi)).rounded())
        guard bpm > 0 && bpm < 300 else { return nil }   // reject implausible derived BPM, never guess
        return OuraHR(ringTimestamp: ringTimestamp, bpm: bpm, ibiMs: ibi)
    }

    // MARK: - IBI + amplitude, byte-scatter packed (0x60; s6.1)

    /// Decode the 0x60 ibi_and_amplitude_event: a fixed 14-byte packet holding 6 IBIs (ms) + PPG
    /// amplitudes. Each 11-bit IBI is gathered from SCATTERED bytes, NOT a linear bitstream — per the
    /// ring's native `parse_api_ibi_and_amplitude_event`: `ibi[k] = (b[6+k]&1) | (b[k]<<3) | <2 hi bits
    /// from the b[12]/b[13] nibbles>`. Amplitude = `(b[6+k] >> 1) << shift`, exponent = low nibble of
    /// b[13] (shift = (n==7) ? 0 : n+1). Returns nil on a short body.
    ///
    /// NOTE (#511, decode fix): the previous layout read the body as a linear MSB-first bitstream, which
    /// only ever recovered the FIRST IBI correctly and scrambled the other five — a real overnight
    /// capture decoded to an 82% beat-to-beat >200ms "jump" rate (not a heartbeat train). This
    /// byte-scatter layout, cross-checked against the same capture, yields a coherent ~60 bpm train
    /// (10% jump rate) that tracks the night's sleep stages and its day/night dip. Validated against
    /// the `open_oura` decompiled `parse_api_ibi_and_amplitude_event`.
    /// - Parameter channel: which tag's record this is. 0x60 and 0x44 share this layout byte for byte,
    ///   so they share the decoder — but they are different tags on the wire, and the caller states
    ///   which one it routed here so the beat carries its true origin (#1071 follow-up). Defaults to
    ///   0x60's channel, which is what every existing call site means.
    public static func decodeIBIAmplitude(_ rec: OuraRecord,
                                          channel: OuraIBIChannel = .ibiAmplitude) -> [OuraIBI]? {
        let b = rec.payload
        guard b.count >= 14 else { return nil }   // fixed 14-byte packet (body bytes 6..19)
        let b12 = Int(b[12]), b13 = Int(b[13])
        let n = b13 & 0x0F
        let shift = (n == 7) ? 0 : (n + 1)
        let ibi = [
            (Int(b[6])  & 1) | (Int(b[0]) << 3) | ((b12 >> 5) & 6),
            (Int(b[7])  & 1) | (Int(b[1]) << 3) | ((b12 >> 3) & 6),
            (Int(b[8])  & 1) | (Int(b[2]) << 3) | ((b12 >> 1) & 6),
            (Int(b[9])  & 1) | (Int(b[3]) << 3) | ((b12 & 3) << 1),
            (Int(b[10]) & 1) | (Int(b[4]) << 3) | ((b13 >> 5) & 6),
            (Int(b[11]) & 1) | (Int(b[5]) << 3) | ((b13 >> 3) & 6),
        ]
        var out: [OuraIBI] = []
        for k in 0..<6 {
            guard ibi[k] > 0 else { continue }                 // drop a zero IBI, never invent one
            let amp = (Int(b[6 + k]) >> 1) << shift            // 7-bit mantissa << exponent
            out.append(OuraIBI(ringTimestamp: rec.ringTimestamp, ibiMs: ibi[k], amplitude: amp,
                               channel: channel))
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - Green IBI + amplitude CANDIDATE decode (0x71; s6.2, upstream #287)

    /// CANDIDATE decode of the 0x71 green_ibi_and_amp_event, ported verbatim from ringverse's
    /// `p_green_ibi_and_amp` (parse.js, firmware @0x503960): 5 densely bit-packed 11-bit IBIs +
    /// amplitudes (7-bit mantissa << shift), first entry amplitude-only (`ibiMs == 0`), timestamps
    /// walking backward from the event time by each IBI in turn (caller's job — entries are returned
    /// in that walk order). `shift` comes from payload[13] bits [2:0] (`s == 7 → 0`, else `s+1`);
    /// bit [3] set means a firmware-layout mismatch → nil (never guess).
    ///
    /// TIER-B (#287): this layout has NO verified NOOP capture yet — the result is for the 0x71
    /// fixture-capture log ONLY (side-by-side with the raw bytes, cross-checked against concurrent
    /// live-HR R-R), never a stored rrInterval. Promote only after a real capture validates it.
    /// Payload indexing: ringverse's `b[i]` spans the whole frame (type/len/rt4/body); our `payload`
    /// starts at spec offset 6, so `b[i] == payload[i-6]`. Strict 14-byte gate (= wire len 18).
    public static func decodeGreenIBIAmpCandidate(payload p: [UInt8], ringTimestamp: UInt32)
        -> (shift: Int, samples: [OuraIBI])? {
        guard p.count == 14 else { return nil }
        let b13 = Int(p[13])
        guard (b13 >> 3) & 1 == 0 else { return nil }   // reserved bit set → firmware mismatch
        let s = b13 & 7
        let shift = (s == 7) ? 0 : s + 1
        let b12 = Int(p[12])
        // Each 11-bit IBI: 1 low bit (an amplitude byte's LSB) | 8 mid bits (a full byte << 3)
        // | 2 bits [2:1] from the pack bytes. Ordering per the firmware's scrambled layout.
        let ds = [
            (Int(p[10]) & 1) | (Int(p[4]) << 3) | ((b13 >> 5) & 6),
            (Int(p[9]) & 1) | (Int(p[3]) << 3) | ((b12 & 3) << 1),
            (Int(p[8]) & 1) | (Int(p[2]) << 3) | ((b12 >> 1) & 6),
            (Int(p[7]) & 1) | (Int(p[1]) << 3) | ((b12 >> 3) & 6),
            (Int(p[6]) & 1) | (Int(p[0]) << 3) | ((b12 >> 5) & 6),
        ]
        let amps = (6...10).map { (Int(p[$0]) >> 1) << shift }
        var samples = [OuraIBI(ringTimestamp: ringTimestamp, ibiMs: 0, amplitude: amps[0])]
        for i in 0..<5 {
            samples.append(OuraIBI(ringTimestamp: ringTimestamp, ibiMs: ds[i], amplitude: amps[i]))
        }
        return (shift, samples)
    }

    // MARK: - Green IBI quality, 2 bytes/sample (0x80; s6.4)

    /// Decode the 0x80 green_ibi_quality_event: per 2-byte sample `ibi_ms = (b1 & 7) | (b0 << 3)`
    /// (an 11-bit value, high byte first — NOT a little-endian u16), `quality = (b1 >> 3) & 3`. Accept a
    /// sample only when `quality == 1` (the ring's "good beat" flag) and the IBI is physiological
    /// (300..2000 ms). Up to 7 samples per 14-byte record. Per the native `parse_api_green_ibi_quality
    /// _event`. Returns nil on a short body.
    ///
    /// NOTE (#511, decode fix): the previous layout read a little-endian u16 and masked bits 0-10, placing
    /// the high byte in the LOW bits — a bit-order error that scrambled the interval (real-capture
    /// within-record jitter 583ms). This high-byte-first layout with the `quality == 1` gate yields a
    /// clean beat train (45ms jitter) and keeps MORE good beats. Validated against `open_oura`.
    public static func decodeGreenIBIQuality(_ rec: OuraRecord) -> [OuraIBI]? {
        let b = rec.payload
        guard b.count >= 2 else { return nil }
        let maxSamples = 7                            // s6.4: 7 samples per 14-byte record
        var out: [OuraIBI] = []
        var i = 0
        var sampleCount = 0
        while i + 1 < b.count && sampleCount < maxSamples {
            let ibi = (Int(b[i + 1]) & 0x07) | (Int(b[i]) << 3)   // high byte first
            let quality = (Int(b[i + 1]) >> 3) & 0x03
            if quality == 1 && ibi >= 300 && ibi <= 2000 {
                out.append(OuraIBI(ringTimestamp: rec.ringTimestamp, ibiMs: ibi,
                                   channel: .greenQuality))
            }
            i += 2
            sampleCount += 1
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - SpO2 IBI + amplitude, REVERSE byte order (0x6E; s6.3)

    /// Decode the 0x6E spo2_ibi_and_amplitude_event: byte6 bits [7:6]=flag+shift, [3:0]=mode;
    /// 5 IBIs as 8-bit counts x8 read bytes 11->7 (REVERSE). Per OURA_PROTOCOL.md s6.3. Returns nil on
    /// a short body. (The reverse read is the footgun: we walk index 11 down to 7.)
    ///
    /// SCOPE NOTE (honest, not accidental): the 0x6E record also carries a 7-amplitude PPG channel
    /// (s6.3: "7 amplitudes: first byte<<3, rest byte<<shift"). NOOP v1 deliberately decodes the R-R
    /// (IBI) channel ONLY and drops the amplitude channel, exactly as the 0x47 motion decoder is held
    /// out of v1 scope. This partial decode is an explicit scope choice, not a missed field.
    public static func decodeSpO2IBI(_ rec: OuraRecord) -> [OuraIBI]? {
        let b = rec.payload
        // body[0] is spec offset 6; the 5 IBI bytes are spec offsets 7..11 => body[1..5], read reversed.
        guard b.count >= 6 else { return nil }
        var out: [OuraIBI] = []
        var idx = 5
        while idx >= 1 {
            let ibi = Int(b[idx]) * 8                  // 8-bit count x8 -> ms
            if ibi > 0 {
                out.append(OuraIBI(ringTimestamp: rec.ringTimestamp, ibiMs: ibi, channel: .spo2Ibi))
            }
            idx -= 1
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - HRV / RMSSD (0x5D; s6.9)

    /// Decode the 0x5D hrv_event: a run of `(u8 avg HR bpm, u8 avg RMSSD ms)` pairs, ONE per 5-min bucket
    /// (per open_oura `decode_hrv` / OURA_PROTOCOL.md s6.9). The previous layout read a 4-byte
    /// `(u16 time, int8, int8)` stride — a mis-framing: it garbled the first (hr,rmssd) byte-pair into a
    /// bogus `time_ms`, sign-flipped the RMSSD byte, and only its `b1` accidentally landed on a real HR
    /// byte. Both bytes are UNSIGNED (no scaling). Returns nil on an empty or ODD-length body (a partial
    /// pair is never emitted). Validated against a real overnight: the hr byte tracks sleeping HR (~52 bpm,
    /// matching the #511 IBI-derived median).
    ///
    /// PADDING (#1128): a record that closes early pads its tail with a `00 00` pair, and that is NOT a
    /// reading — a stored `hr_bpm: 0` is a value the ring never asserted, indistinguishable downstream
    /// from a measurement. Observed on a real overnight: 2 of 22 records were partial, both padded, and
    /// both zero pairs persisted into the 5-min series beside 110 genuine buckets running 45-64 bpm.
    /// They are skipped here, at decode, so an absent bucket stays absent instead of becoming a zero one.
    ///
    /// The test is BOTH bytes zero — the exact padding signature — not `hrBpm == 0` alone. A lone zero HR
    /// beside a non-zero RMSSD has never been observed, and if it ever occurs it is a DIFFERENT fault (a
    /// real record with a bad byte) that should stay visible rather than be silently swallowed by a
    /// padding rule. Narrower is the honest choice while one night is all the evidence there is.
    ///
    /// `index` advances for EVERY pair, including a skipped one, because it is not a label: the consumer
    /// derives the bucket's wall-clock from it (`OuraStreamMapping`, `bucketTs = ts - index * 300`).
    /// Renumbering the survivors would slide every later bucket 5 minutes. That is invisible for TAIL
    /// padding — the only shape observed — which is exactly why it is pinned by test instead of by luck.
    public static func decodeHRV(_ rec: OuraRecord) -> [OuraHRV]? {
        let b = rec.payload
        guard b.count >= 2, b.count % 2 == 0 else { return nil }   // N complete (hr, rmssd) pairs
        let pairCount = b.count / 2          // BEFORE any padding pair is dropped — see `OuraHRV.count`
        var out: [OuraHRV] = []
        var i = 0
        var index = 0
        while i + 2 <= b.count {
            let hr = Int(b[i]), rmssd = Int(b[i + 1])
            if !(hr == 0 && rmssd == 0) {
                out.append(OuraHRV(ringTimestamp: rec.ringTimestamp, index: index,
                                   hrBpm: hr, rmssdMs: rmssd, count: pairCount))
            }
            i += 2
            index += 1
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - Bed window (0x76; s6.12)

    /// Decode a 0x76 bedtime_period: start then end, both uint32 LE ring-times. Nil on any other length,
    /// on an empty or reversed window, and on an end later than the record itself: the ring reports a
    /// window it has already seen, so a future end is a misread, not a bedtime.
    /// Kotlin twin: `OuraDecoders.decodeBedtimePeriod`.
    public static func decodeBedtimePeriod(_ rec: OuraRecord) -> OuraBedtimePeriod? {
        let b = rec.payload
        guard b.count == 8,
              let start = UInt32(exactly: u32le(b, 0)), let end = UInt32(exactly: u32le(b, 4)),
              start < end, end <= rec.ringTimestamp else { return nil }
        return OuraBedtimePeriod(ringTimestamp: rec.ringTimestamp,
                                 startRingTimestamp: start, endRingTimestamp: end)
    }

    // MARK: - SpO2 per-sample (0x6F; s6.5)

    /// Decode the 0x6F spo2_event: byte6 bits [7:4]=SpO2 base/status field, [3:0]=status flag; then one
    /// uint8 SpO2 value per second from byte7 onward (optional 0xFF terminator). Per OURA_PROTOCOL.md
    /// s6.5. Returns nil on a short body.
    ///
    /// UNIT TAG: these samples carry the default `unit: "raw"`, which is a legacy CHANNEL label, not a
    /// claim about the quantity — 0x6F is a firmware-computed PERCENTAGE (s6.5, corroborated by
    /// open_oura), unlike 0x77 which really is a raw DC channel and tags itself `"dc_raw"`. The string
    /// is deliberately left alone: it is a persisted column (`Database.swift` spo2 `unit`), no consumer
    /// branches on it (only the CLI dump and one log line read it), and rewriting it would split stored
    /// history across two spellings of the same channel for a cosmetic gain. Kotlin matches exactly.
    ///
    /// s6.5 also records an OPEN ISSUE: ~47% of decoded 0x6F samples exceed 100%, which no ground truth
    /// yet explains, so no offset is applied here — a guessed calibration would be worse than the gap.
    /// These land in the RAW channel (`SpO2Sample.red`), never in `spo2Pct`, so an impossible value is
    /// not surfaced as a Blood Oxygen reading.
    public static func decodeSpO2PerSample(_ rec: OuraRecord) -> [OuraSpO2]? {
        let b = rec.payload
        guard b.count >= 2 else { return nil }
        // byte6 high nibble [7:4] is a base/status field, NOT an offset to add to each sample. Real Gen 3
        // captures (#968, pipiche38) show samples[] are DIRECT SpO2 percentages (~95-96), so adding the
        // scaled base produced impossible ~223% readings. The samples themselves are the percentage.
        var out: [OuraSpO2] = []
        var i = 1
        while i < b.count {
            let raw = Int(b[i])
            if raw == 0xFF { break }                  // terminator
            // The samples are one PER SECOND, so each carries its position in the record: `ringTimestamp`
            // stays the record's anchor and the consumer spreads them over their own seconds. Without the
            // position the offset is unrecoverable downstream and 12 of every 13 samples collide away on
            // the `(deviceId, ts)` primary key (#1070).
            out.append(OuraSpO2(ringTimestamp: rec.ringTimestamp, value: raw, index: out.count))
            i += 1
        }
        return out.isEmpty ? nil : stampSampleCount(out)
    }

    /// Fill in `count` (the number of samples the record yielded) on every sample of one record. The
    /// total is only known once the body has been walked, so the decoders stamp `index` inline and the
    /// count in one pass at the end.
    private static func stampSampleCount(_ samples: [OuraSpO2]) -> [OuraSpO2] {
        let n = samples.count
        return samples.map {
            OuraSpO2(ringTimestamp: $0.ringTimestamp, value: $0.value, unit: $0.unit, index: $0.index, count: n)
        }
    }

    // MARK: - SpO2 stable, BIG-endian (0x7B; s6.6)

    /// Decode the 0x7B spo2_stable_event: a SINGLE uint16 BIG-endian at bytes 6-7. This is the lone
    /// exception to the LE default. Per OURA_PROTOCOL.md s6.6. Returns nil on a short body.
    public static func decodeSpO2Stable(_ rec: OuraRecord) -> OuraSpO2? {
        let b = rec.payload
        guard b.count >= 2 else { return nil }
        let value = u16be(b, 0)                       // BIG-endian footgun
        return OuraSpO2(ringTimestamp: rec.ringTimestamp, value: value)
    }

    // MARK: - SpO2 DC, sign-magnitude deltas (0x77; s6.7)

    /// Decode the 0x77 spo2_dc_event: byte6 bit[7]=HDR low bit, bit[6]=hasBase, bits[5:4]=scale shift.
    /// If hasBase: bytes 7-9 = 24-bit LE base. Remaining bytes are sign-magnitude int8 deltas:
    /// v=(int8)raw; mag=|v|<<scale; out = v<0 ? -mag : mag, accumulated. Per OURA_PROTOCOL.md s6.7.
    public static func decodeSpO2DC(_ rec: OuraRecord) -> [OuraSpO2]? {
        let b = rec.payload
        guard b.count >= 1 else { return nil }
        let header = Int(b[0])
        let hasBase = (header & 0x40) != 0
        let scale = (header >> 4) & 0x03
        var i = 1
        var acc = 0
        if hasBase {
            guard b.count >= 4 else { return nil }
            acc = u24le(b, 1)
            i = 4
        }
        var out: [OuraSpO2] = []
        if hasBase {
            out.append(OuraSpO2(ringTimestamp: rec.ringTimestamp, value: acc, unit: "dc_raw", index: 0))
        }
        while i < b.count {
            let v = Int(Int8(bitPattern: b[i]))
            let mag = abs(v) << scale
            acc += (v < 0) ? -mag : mag
            // Same per-sample position as 0x6F (see #1070): this record is multi-sample too, and its
            // samples reach the same `(deviceId, ts)`-keyed table, so they collide the same way.
            out.append(OuraSpO2(ringTimestamp: rec.ringTimestamp, value: acc, unit: "dc_raw", index: out.count))
            i += 1
        }
        return out.isEmpty ? nil : stampSampleCount(out)
    }

    // MARK: - Temperature (0x46 / 0x69 / 0x75; s6.8)

    /// Decode the 0x46 temp_event: up to 7 samples, each int16 LE / 100 = C. Even body length.
    /// Per OURA_PROTOCOL.md s6.8. Returns nil on a short/odd body.
    ///
    /// ROBUSTNESS (s6.8): the record holds at most 7 samples. We cap the read at 7; sample bytes beyond
    /// the 7th are a misframe (a longer record is not a real temp_event) and are ignored.
    public static func decodeTemp(_ rec: OuraRecord) -> [OuraTemp]? {
        let b = rec.payload
        guard b.count >= 2, b.count % 2 == 0 else { return nil }
        let maxSamples = 7                            // s6.8: up to 7 samples per temp_event
        var out: [OuraTemp] = []
        var i = 0
        while i + 1 < b.count && out.count < maxSamples {
            let c = Double(i16le(b, i)) / 100.0
            out.append(OuraTemp(ringTimestamp: rec.ringTimestamp, celsius: c))
            i += 2
        }
        return out.isEmpty ? nil : out
    }

    /// Decode the 0x69 temp_period: a single int16 LE / 100 = C. Per OURA_PROTOCOL.md s6.8.
    public static func decodeTempPeriod(_ rec: OuraRecord) -> OuraTemp? {
        let b = rec.payload
        guard b.count >= 2 else { return nil }
        return OuraTemp(ringTimestamp: rec.ringTimestamp, celsius: Double(i16le(b, 0)) / 100.0)
    }

    /// Decode the 0x75 sleep_temp_event: uint16 LE / 100 = C, 30-second spacing. Per OURA_PROTOCOL.md
    /// s6.8. Returns nil on a short/odd body.
    public static func decodeSleepTemp(_ rec: OuraRecord) -> [OuraTemp]? {
        let b = rec.payload
        guard b.count >= 2, b.count % 2 == 0 else { return nil }
        var out: [OuraTemp] = []
        var i = 0
        while i + 1 < b.count {
            let c = Double(u16le(b, i)) / 100.0       // unsigned for sleep temp
            out.append(OuraTemp(ringTimestamp: rec.ringTimestamp, celsius: c))
            i += 2
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - Battery (0x0D outer response; s6.10)

    /// Decode the 0x0D battery response BODY (the 8 bytes after `0d <len>`). percent at body[0];
    /// voltage estimate as uint16 LE at body[4..6] (fallback only). charging_progress at body[1],
    /// recommended_flag at body[2]. Per OURA_PROTOCOL.md s6.10. Returns nil on a short body.
    ///
    /// CONFLICT (s6.10): open_oura-r3 reads percent at body[0], open_ring reads voltage at [4]. NOOP
    /// rule: percent from body[0]; voltage from [4..6] is a fixture-validated fallback estimate only.
    public static func decodeBattery(_ body: [UInt8]) -> OuraBattery? {
        guard body.count >= 3 else { return nil }
        let percent = Int(body[0])
        guard percent <= 100 else { return nil }       // a >100 "percent" is a misread, not a guess
        let chargingProgress = Int(body[1])
        let voltage: Int? = body.count >= 6 ? u16le(body, 4) : nil
        // charging_progress > 0 indicates an active charge cycle (per s6.10 field name).
        return OuraBattery(percent: percent, voltageMv: voltage, charging: chargingProgress > 0)
    }

    // MARK: - Time sync (0x42; s6.11)

    /// Decode the 0x42 time-sync ind: bytes 6-13 = int64 LE epoch ms; byte14 = int8 tz offset in
    /// 30-min units (x1800 = seconds). Per OURA_PROTOCOL.md s6.11. Returns nil on a short body.
    public static func decodeTimeSync(_ rec: OuraRecord) -> OuraTimeSync? {
        let b = rec.payload
        // body[0..8] = epoch ms (8 bytes), body[8] = tz offset.
        guard b.count >= 9 else { return nil }
        var epoch: UInt64 = 0
        for k in 0..<8 { epoch |= UInt64(b[k]) << (8 * k) }
        let tz = Int(Int8(bitPattern: b[8])) * 1800
        return OuraTimeSync(ringTimestamp: rec.ringTimestamp,
                            epochMs: Int64(bitPattern: epoch), tzOffsetSeconds: tz)
    }

    // MARK: - RTC beacon (0x85; s6.15)

    /// Decode the 0x85 rtc_beacon_ind: unix_s u32 LE, reserved 4 B, trailer u16 LE in {0x01F6,0x01F8}.
    /// Per OURA_PROTOCOL.md s6.15. Returns nil on a short body.
    public static func decodeRtcBeacon(_ rec: OuraRecord) -> OuraRtcBeacon? {
        let b = rec.payload
        guard b.count >= 4 else { return nil }
        return OuraRtcBeacon(ringTimestamp: rec.ringTimestamp, unixSeconds: u32le(b, 0))
    }

    // MARK: - State / wear (0x45 / 0x53; s6.15)

    /// Decode the 0x45 state_change_ind / 0x53 wear_event: byte6 = STATE_* enum; optional trailing
    /// UTF-8 string when payload > 5. Per OURA_PROTOCOL.md s6.15. Returns nil on an empty body.
    public static func decodeState(_ rec: OuraRecord) -> OuraState? {
        let b = rec.payload
        guard let code = b.first else { return nil }
        var text: String? = nil
        if b.count > 5 {
            text = String(bytes: b[1...], encoding: .utf8)?
                .trimmingCharacters(in: CharacterSet(charactersIn: "\u{0000}"))
        }
        return OuraState(ringTimestamp: rec.ringTimestamp, stateCode: Int(code), text: text)
    }

    // MARK: - Feature-status read reply (0x2F sub-op 0x21; s5.6 / s7.1)

    /// Decode a feature-status read reply's SUB-BODY (the bytes AFTER the `0x21` sub-op) into
    /// `feature, mode, status, state, subscription`, the ring's own feature report [open_oura-feat]. The
    /// observed daytime-HR reply is `2f 06 21 02 01 11 02 00` → sub-body `02 01 11 02 00`. Returns nil on a
    /// short body (< 5) so a truncated reply never fabricates a status. READ-ONLY diagnostic.
    public static func decodeFeatureStatus(_ subBody: [UInt8]) -> OuraFeatureStatus? {
        guard subBody.count >= 5 else { return nil }
        return OuraFeatureStatus(feature: Int(subBody[0]), mode: Int(subBody[1]),
                                 status: Int(subBody[2]), state: Int(subBody[3]),
                                 subscription: Int(subBody[4]))
    }

    // MARK: - Debug text (0x43; s6.15)

    /// Decode the 0x43 debug_event: ASCII state strings. Per OURA_PROTOCOL.md s6.15. Returns nil when
    /// the body is empty or not decodable text.
    public static func decodeDebugText(_ rec: OuraRecord) -> String? {
        guard !rec.payload.isEmpty else { return nil }
        return String(bytes: rec.payload, encoding: .utf8)
    }

    // MARK: - Sleep phase, 2-bit codes (0x4E / 0x5A; s6.12)

    /// Decode the 0x4E/0x5A sleep_phase_details: byte6 = header; phase codes are 2-bit, 4 per byte
    /// (bits [7:6][5:4][3:2][1:0]); codes 0=deep, 1=light, 2=rem, 3=awake per open_oura's VALIDATED
    /// `decode_sleep_phases` mapping (see OuraSleepStage). Returns nil on a short body. The header
    /// byte is skipped; phase bytes follow.
    public static func decodeSleepPhase(_ rec: OuraRecord) -> [OuraSleepPhase]? {
        let b = rec.payload
        // body[0] is the header (spec offset 6); phase codes begin at body[1].
        guard b.count >= 2 else { return nil }
        // #1246: a whole record of `0xFF` is an UNWRITTEN (erased-flash) hypnogram page, not sleep — the
        // ring serves pages of it for a stretch it never classified (confirmed on-device: SpO2/R-R go dark
        // in the SAME window). The 2-bit unpack would read each `0xFF` as `11 11 11 11` = four `awake`,
        // manufacturing hours of fake wake (one night: 320 of 334 "awake" min were padding → 36 %
        // efficiency). Detect it at the RECORD level (unambiguous; a byte-level filter would eat the four
        // genuine `awake` epochs that also encode as `0xFF`) and flag the epochs `unwritten` so the
        // assembler drops them as a GAP while they still hold their place in the time axis.
        // Require ≥2 code bytes so a LONE 0xFF byte — four genuine `awake` epochs, which also encode as
        // 0xFF (the reporter's explicit caution) — is never mistaken for an erased page. Observed erased
        // pages are whole ~13-byte records; a single byte is real wake.
        let codeBytes = b.dropFirst()
        let codeCount = codeBytes.count
        let allUnwritten = codeCount >= 2 && codeBytes.allSatisfy { $0 == 0xFF }
        // #1284: a PARTLY-written page fills front-to-back and leaves the TAIL as 0xFF padding, which the
        // whole-record rule above misses — so the trailing pad still unpacks as `run*4` epochs of fake
        // `awake` (measured ~86-88 min/night on hardware, pushing efficiency far below WHOOP's). Flag a
        // TRAILING run of >= `minTrailingUnwritten` consecutive 0xFF code bytes (to the record's end) as
        // unwritten too. Trailing-only + a run floor, on purpose: a leading/interior 0xFF run is left as
        // real wake (the ring wrote it; a genuinely pre-onset run is dropped separately by the assembler's
        // onset clip), and a short trailing run is spared as possible real end-of-page wake. `minTrailing`
        // is the tunable safety margin between "padding" and "a long real wake block at a page boundary".
        // The floor is clamped to >= 2: a LONE trailing 0xFF is four genuine awake epochs (the #1246 case),
        // and the whole-record rule above only fires at codeCount >= 2 — the trailing rule must never undercut
        // that even if `minTrailingUnwritten` is lowered by someone who hasn't read #1284. So the constant is
        // freely tunable upward, but can never drop low enough to eat a single real-wake byte.
        let effectiveFloor = max(2, Self.minTrailingUnwritten)
        let trailingFF = codeBytes.reversed().prefix { $0 == 0xFF }.count
        let trailingStart = trailingFF >= effectiveFloor ? codeCount - trailingFF : codeCount
        var out: [OuraSleepPhase] = []
        var index = 0
        for k in 1..<b.count {
            let byte = b[k]
            // Whole erased page (#1246), or this byte is inside the trailing 0xFF pad (#1284).
            let byteUnwritten = allUnwritten || (k - 1) >= trailingStart
            // MSB-first within the byte: [7:6] is the first code.
            for shift in stride(from: 6, through: 0, by: -2) {
                let code = Int((byte >> UInt8(shift)) & 0x03)
                if let stage = OuraSleepStage(rawValue: code) {
                    out.append(OuraSleepPhase(ringTimestamp: rec.ringTimestamp, index: index,
                                              stage: stage, unwritten: byteUnwritten))
                    index += 1
                }
            }
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - Sleep period info (0x6A; s6.12) - Tier B, third-party field names

    /// Decode the 0x6A sleep_period_info: a fixed 10-byte body carrying the ring's OWN per-window sleep
    /// summary — an average heart rate and a CANDIDATE breath rate. Field names and multipliers are a
    /// clean-room fact citation of [open_ring]'s `decode_sleep_period_info_2`
    /// (`parse_api_sleep_period_info`, multipliers from its `.rodata` block); no code is copied. See
    /// `OuraSleepPeriodInfo` for what our own captures do and do not establish, and OURA_PROTOCOL.md
    /// s6.12.
    ///   byte0 = average_hr, u8 × 0.5      (so wire 130 = 65 bpm — NOT a bare bpm byte)
    ///   byte1 = hr_trend,   s8 × 0.0625   (the only SIGNED field in the body)
    ///   byte2 = mzci,       u8 × 0.0625
    ///   byte3 = dzci,       u8 × 0.0625
    ///   byte4 = breath,     u8 / 8.0      (breaths per minute — the reason this tag matters)
    ///   byte5 = breath_v,   u8 / 8.0
    ///   byte6 = motion_count, u8          (source DECLARES < 121)
    ///   byte7 = sleep_state,  u8          (source DECLARES ∈ {0,1,2})
    ///   byte8-9 = cv, u16 LE / 65536      (so [0,1))
    ///
    /// Returns nil on a short body OR when either declared invariant is violated. Rejecting on the
    /// invariants is deliberate and is what makes this decode falsifiable rather than credulous: the
    /// source's own parser throws there, so a body that breaks them is not this layout, and the honest
    /// answer is "not decoded" rather than a number built from bytes that mean something else. It costs
    /// nothing on real data — all 3 493 records across four consecutive Gen 3 overnights pass both.
    public static func decodeSleepPeriodInfo(_ rec: OuraRecord) -> OuraSleepPeriodInfo? {
        let b = rec.payload
        guard b.count >= 10 else { return nil }
        let motionCount = Int(b[6])
        let sleepState = Int(b[7])
        guard motionCount < 121, sleepState <= 2 else { return nil }   // the source's own invariants
        return OuraSleepPeriodInfo(
            ringTimestamp: rec.ringTimestamp,
            averageHrBpm: Double(b[0]) * 0.5,
            hrTrend: Double(Int8(bitPattern: b[1])) * 0.0625,
            mzci: Double(b[2]) * 0.0625,
            dzci: Double(b[3]) * 0.0625,
            breathsPerMin: Double(b[4]) / 8.0,
            breathVariability: Double(b[5]) / 8.0,
            motionCount: motionCount,
            sleepState: sleepState,
            cv: Double(u16le(b, 8)) / 65536.0)
    }

    // MARK: - Motion period, 2-bit MOTION_STATE codes (0x6B; s6.13)

    /// Decode the 0x6B motion_period: a compact run of 2-bit MOTION_STATE codes. Layout cross-checked
    /// against the native `parse_api_motion_period` (attribution, not a port — re-derived from a real
    /// capture; OURA_PROTOCOL.md s6.13), the SAME shape as the validated `decodeSleepPhase` (one header
    /// byte, then 2-bit codes from byte 1):
    ///   byte0 = header — bits[7:6] period_type; bits[5:4] = `count` of valid codes in the FINAL byte;
    ///           bits[3:0] = a rolling mod-16 sequence counter (record ordering / dedup, not a state).
    ///   byte1… = 2-bit codes, 4 per byte, MSB-first ([7:6][5:4][3:2][1:0]); every byte carries 4 codes
    ///           EXCEPT the last, which carries `count` — where `count == 0` means 4 (a full final byte):
    ///           the field is only 2 bits but the byte holds up to 4 codes, so 4 has to wrap to 0. In a real
    ///           capture all 81 `count == 0` records have a NON-ZERO final byte (0xc0/0x80/0x40 — real
    ///           codes), never 0x00, confirming 0 ⇒ 4 rather than 0 ⇒ empty.
    /// 0=NO_MOTION, 1=RESTLESS, 2=TOSSING, 3=ACTIVE. Returns nil on a body too short to hold the header
    /// plus one code byte (< 2), or when no codes result.
    ///
    /// The header's low-nibble sequence counter is what pins this layout: in a real capture it increments
    /// and wraps mod-16 across consecutive records (…c, d, e, f, 0, 1…), proving byte0 is a header and the
    /// codes begin at byte1 — NOT the earlier reading (byte0/1 a 12-bit period, codes from byte2), which
    /// dropped the first code byte and read phantom codes from the final byte's padding.
    public static func decodeMotionPeriod(_ rec: OuraRecord) -> [OuraMotion]? {
        let b = rec.payload
        guard b.count >= 2 else { return nil }
        let countField = Int((b[0] >> 4) & 0x03)     // bits[5:4] of the header: codes in the FINAL byte
        let lastCount = countField == 0 ? 4 : countField   // 0 encodes a full (4-code) final byte
        var out: [OuraMotion] = []
        var index = 0
        for k in 1..<b.count {
            let n = (k == b.count - 1) ? lastCount : 4   // last byte carries `lastCount` codes; others 4
            let byte = b[k]
            for j in 0..<n {
                let code = Int((byte >> UInt8(6 - 2 * j)) & 0x03)
                if let state = OuraMotionState(rawValue: code) {
                    out.append(OuraMotion(ringTimestamp: rec.ringTimestamp, index: index, state: state))
                    index += 1
                }
            }
        }
        return out.isEmpty ? nil : out
    }

    // MARK: - Motion events, averaged accel vector (0x47; s6.13)

    /// Decode a 0x47 `motion_events` record: a compact per-window motion summary. Layout is a
    /// byte-for-byte port of open_oura's `decode_motion` / native `parse_api_motion_events`
    /// (clean-room fact citation; OURA_PROTOCOL.md s6.13):
    ///   byte0 >> 5      = orientation (0…7)
    ///   byte0 & 0x1f    = motion_seconds (0…31)
    ///   byte1/2/3       = avg X/Y/Z, signed int8 × 8
    ///   byte4 (opt)     = low_intensity: bit 0x40 set ⇒ INVALID (whole record → nil); else `& 0x3f`
    ///   byte5 (opt)     = high_intensity: bit 0x40 set ⇒ INVALID (whole record → nil); else `& 0x3f`
    /// Needs ≥ 4 bytes (orientation/motion_seconds + the 3 axes); low/high intensity are optional. The
    /// avg vector is the SAME averaged-accel shape as a WHOOP 4.0 gravity sample. NOTE (validated
    /// on-device #804): 0x47 is MOVEMENT-GATED — the ring emits it only while moving, so there is no
    /// still/1 g sample; `motion_seconds` / intensity are the activity signal, not a gravity magnitude.
    public static func decodeMotionEvents(_ rec: OuraRecord) -> OuraMotionEvent? {
        let b = rec.payload
        guard b.count >= 4 else { return nil }
        var low: Int? = nil
        if b.count >= 5 {
            guard b[4] & 0x40 == 0 else { return nil }
            low = Int(b[4] & 0x3f)
        }
        var high: Int? = nil
        if b.count >= 6 {
            guard b[5] & 0x40 == 0 else { return nil }
            high = Int(b[5] & 0x3f)
        }
        return OuraMotionEvent(
            ringTimestamp: rec.ringTimestamp,
            orientation: Int(b[0] >> 5),
            motionSeconds: Int(b[0] & 0x1f),
            avgX: Int(Int8(bitPattern: b[1])) * 8,
            avgY: Int(Int8(bitPattern: b[2])) * 8,
            avgZ: Int(Int8(bitPattern: b[3])) * 8,
            lowIntensity: low,
            highIntensity: high)
    }

    // MARK: - Activity info (0x50; s6.13) - Tier B, third-party formula

    /// Decode the 0x50 activity_info record: byte0 = a `state` code (activity-category; meaning
    /// unconfirmed), every following byte = one MET sample. Formula (OURA_PROTOCOL.md s6.13, [oura-rs],
    /// clean-room fact citation): `met = byte * 0.1` for byte < 0x80, else `met = 12.8 + (byte - 128) * 0.2`
    /// (a two-slope encoding: 0.1-MET resolution up to 12.7, coarser 0.2 steps above). THIRD-PARTY and NOT
    /// ground-truth-validated against the Oura app, so this stays Tier B end to end: OuraDriver gates it
    /// behind `allowTierB`, and OuraStreamMapping never folds it into a durable stream. Values are
    /// normalised to 2 decimal places so a decoded MET compares exactly against its fixture (0.1 is not
    /// exactly representable in binary floating point). Returns nil on an empty body - a record with no
    /// state byte decodes to nothing, never a guess.
    public static func decodeActivityInfo(_ rec: OuraRecord) -> OuraActivityInfo? {
        let b = rec.payload
        guard let state = b.first else { return nil }
        let met: [Double] = b.dropFirst().map { byte in
            let raw = byte < 0x80 ? Double(byte) * 0.1 : 12.8 + (Double(byte) - 128.0) * 0.2
            return (raw * 100).rounded() / 100
        }
        return OuraActivityInfo(ringTimestamp: rec.ringTimestamp, state: Int(state), met: met)
    }

    // MARK: - Real steps features (0x7E/0x7F; s6.13) - Tier B, third-party formula

    /// The byte offset at which a real_steps record's packed field block starts, per tag.
    ///
    /// `0x7E` starts at byte 0. **`0x7F` starts at byte 2** - its block is shifted by two bytes, so
    /// applying `0x7E`'s layout to it (what this decoder did until 2026-08-01) mis-assembles every
    /// field. Established from a real 5,122-record capture:
    /// - Aligning `0x7F`'s per-byte statistics onto `0x7E`'s scores a **+2** shift at total error 19.0
    ///   vs 58.6 for the next-best offset (a 3x separation); at +2 the per-byte mean, standard
    ///   deviation AND MSB-set rate all match.
    /// - The carry-bit test is decisive: fields 0/8 take their 9th bit from a neighbouring byte's MSB,
    ///   which for a real carry bit sits near 50% set. `0x7E` reads 49.7%/49.0%; `0x7F` at the OLD
    ///   (unshifted) offsets read 41.6%/**17.5%** - byte 11 at 17.5% is plainly a data byte, not a
    ///   carry bit - and at +2 reads 51.6%/45.3%.
    /// - Behaviourally, `0x7F`'s field 0 decoded to an INVERTED movement signal (Cohen's d = -1.72
    ///   against a sleep-vs-activity contrast, i.e. higher at rest); at +2 it reads +2.36, matching
    ///   `0x7E`'s own +2.35, and paired-window agreement goes r = -0.557 -> **+0.790**.
    ///
    /// See OURA_PROTOCOL.md s6.13. NOOP's own finding - not in the [oura-rs] source, which applies one
    /// layout to both tags.
    static func realStepsFieldOffset(forTag tag: UInt8) -> Int {
        tag == OuraEventTag.realSteps2.rawValue ? 2 : 0
    }

    /// Decode a `0x7E`/`0x7F` real_steps_features record's bit-packed field block.
    /// Formula ([oura-rs] - Th0rgal/open_oura `crates/oura-protocol/src/events.rs`, clean-room fact
    /// citation, no code copied): fields 0 and 8 are 9-bit values built as `byte*2 + carry_bit`, where
    /// the carry bit is the MSB of a neighboring byte (block byte 3's MSB for field 0, block byte 11's
    /// MSB for field 8) - the same byte then also supplies field 3 / field 11 from its own low 7 bits.
    /// Fields 1, 2, 9, 10 are a bare `byte<<1` (no carry completion). Fields 4-7 and 12-13 are plain
    /// bytes. Returns nil unless the body is exactly 14 bytes (the source's own length gate).
    ///
    /// TAG-DEPENDENT OFFSET (NOOP, 2026-08-01): the block starts at byte 0 for `0x7E` but at **byte 2**
    /// for `0x7F` - see `realStepsFieldOffset(forTag:)` for the evidence. Consequences for `0x7F`:
    /// - It yields **12 fields, not 14**: fields 12/13 would need block bytes 12/13 = record bytes
    ///   14/15, which do not exist in a 14-byte body. They are OMITTED rather than zero-filled - a
    ///   fabricated zero would be indistinguishable from a real one (honest-data invariant).
    /// - CONFIDENCE TIERS on the 12 it does yield, from the same capture: **fields 0-7 are validated**
    ///   (mean and standard deviation match `0x7E`'s to ~1%, and the sleep-vs-activity effect size
    ///   matches within 0.13 on two independent contrasts); **field 8 is likely right** (effect +2.82 vs
    ///   `0x7E`'s +2.33, r = +0.854, but its mean is offset); **fields 9-11 remain uncertain** (they
    ///   improve but do not converge, consistent with the block being truncated by the record boundary).
    ///   All 12 are emitted because the only consumer is the Tier-B research sidecar; nothing is scored.
    public static func decodeRealStepsFields(_ rec: OuraRecord) -> OuraRealStepsFields? {
        let p = rec.payload
        guard p.count == 14 else { return nil }
        let off = realStepsFieldOffset(forTag: rec.type)
        func b(_ i: Int) -> Int { Int(p[off + i]) }
        var fields: [Int] = [
            (b(3) >> 7) | (b(0) << 1),
            b(1) << 1,
            b(2) << 1,
            b(3) & 0x7f,
            b(4), b(5), b(6), b(7),
            (b(11) >> 7) | (b(8) << 1),
            b(9) << 1,
            b(10) << 1,
            b(11) & 0x7f,
        ]
        // Fields 12/13 exist only when the block starts at byte 0 (0x7E); for 0x7F they would read past
        // the 14-byte body, so they are omitted rather than invented.
        if off == 0 {
            fields.append(b(12))
            fields.append(b(13))
        }
        return OuraRealStepsFields(tag: rec.type, ringTimestamp: rec.ringTimestamp, fields: fields)
    }
}
