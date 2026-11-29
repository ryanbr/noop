import Foundation

/// Per-day reuse identity for `IntelligenceEngine.analyzeRecent`'s pass-1 loop.
///
/// The drain this closes (#1005): on a heavy user (21 nights of history, ~178 k HR rows/night, a 1.26 GB
/// store) every `newData` re-score re-read *every* night's raw streams and re-ran `analyzeDay`, even though
/// a post-offload only ever adds rows to the 1–2 most-recent days — measured at a median ~4.6 min / pass,
/// all CPU, and it fires back-to-back through an offload storm. Pass 1 already keeps only each night's small
/// result and NOT the raw streams, and — by that loop's own design note — "every field except recovery is
/// baseline-independent, so pass 2 only re-scores the cheap recovery composite". So a night whose scored
/// inputs are unchanged since it was last scored re-produces a byte-identical result: the engine keeps an
/// in-memory `[day: (key, DayScan)]` cache and reuses the scan when this key matches, skipping the reads +
/// `analyzeDay`. A miss is byte-for-byte the current full path; the cache never touches banking (every day
/// still flows into pass 2), so there is no data-loss surface.
///
/// The cache is per-device and never crosses the `.noopbak` boundary, so it only has to invalidate correctly
/// on one platform; the Kotlin twin (`AnalyzeRecentDayCache`) mirrors the shape but the two key strings are
/// NOT required to match byte-for-byte across platforms. On iOS and macOS it also persists across launches
/// of the same build (#1538, `DayScanCacheStore`), which is why this key must stay a pure function of the
/// store contents and the pass inputs. Kotlin keeps its cache in memory.
public enum AnalyzeRecentDayCache {

    /// WHICH part of a day's cache key moved, for the miss reason on the reuse line (#2073).
    ///
    /// The line has only ever reported how many nights were reused. A healthy pass reuses all but today,
    /// whose heart rate is still growing; a pass that reuses NOTHING has had something shared by every
    /// day's key change, and the two cases need different fixes. A field log showed 0 of 21 on 13 passes
    /// out of 17, each costing about 50 seconds of prep and 1.75M row reads, and the reuse count alone
    /// could not say why. `rrAlias5` is called out separately because it is the one input computed ONCE
    /// per pass and folded into all 21 keys, so it alone can turn a single flip into a total miss.
    ///
    /// Keys are `owner|hrCount:hrMaxTs:anchor:detail|streams`, so the segment that differs names the
    /// cause. Pure, and pinned by the same table of cases as the Kotlin twin.
    public static func missReason(cachedKey: String, freshKey: String) -> String {
        if cachedKey == freshKey { return "none" }
        let a = cachedKey.split(separator: "|", maxSplits: 2, omittingEmptySubsequences: false)
        let b = freshKey.split(separator: "|", maxSplits: 2, omittingEmptySubsequences: false)
        if a.count < 3 || b.count < 3 { return "shape" }
        if a[0] != b[0] { return "owner" }
        if a[1] != b[1] { return "hr" }
        let ra = a[2].range(of: "rrAlias5=").map { String(a[2][$0.upperBound...]) } ?? ""
        let rb = b[2].range(of: "rrAlias5=").map { String(b[2][$0.upperBound...]) } ?? ""
        return ra != rb ? "rrAlias5" : "streams"
    }
    /// The per-day reuse key. Reuse a cached day iff this string is unchanged since the scan was cached.
    ///
    /// - `hrCount` / `hrMaxTs`: the night-window HR fingerprint (row count + newest timestamp) — the SAME
    ///   change witness the whole-pass gate at the top of `analyzeRecent` already trusts, applied here at
    ///   day granularity. Any new/removed HR row moves one of the two.
    /// - `skinAnchorRaw`: the WHOOP 4.0 window-wide skin-temp anchor (nil for a 5/MG, or when unresolved).
    ///   It is window-wide, so a re-anchor caused by *another* night's skin data shifts this night's skin
    ///   conversion without moving this night's HR fingerprint — folding it in makes that invalidate reuse.
    ///   Encoded by raw bit-pattern so the equality check is exact and locale-free.
    /// - `owner`: the resolved owning device id the fingerprint was measured against. The fingerprint is
    ///   already device-scoped, so this is belt-and-suspenders for the **multi-strap** case (a user with
    ///   both a 4.0 and a 5/MG): when a day's resolved owner flips between straps, keying on the owner makes
    ///   the reuse invalidate **explicitly**, rather than relying on two different devices never producing an
    ///   identical `count`+`maxTs` for the same window.
    /// - `streams`: the opaque per-day witness of every OTHER scored stream — PPG-derived HR, R-R,
    ///   respiration, SpO2, gravity, steps, skin temp and events (`WhoopStore.dayStreamFingerprint`).
    ///   #29: a history offload does not commit its channels together, and an offloaded HR row duplicating
    ///   a live one is dropped by `ON CONFLICT DO NOTHING`, so a night can be scored from HR alone and then
    ///   gain its R-R with `hrCount`/`hrMaxTs` completely unmoved. Keyed on HR alone this said "reuse", and
    ///   the HRV-less scan was re-served for the rest of the session — a force refresh included, since
    ///   `force` only bypasses the whole-pass watermark gate. The whole-pass gate had already been widened
    ///   to every stream (`analysisFingerprint`, v2); this is the same widening at day granularity, which is
    ///   where the reuse decision is actually made.
    ///
    /// Inputs that feed `analyzeDay` but are pass-global rather than per-day (profile, baselines1, sleep
    /// need / consistency, habitual midsleep, tz, stager toggles) are NOT in this key — the engine drops the
    /// whole cache when its pass config signature changes, which covers them.
    public static func cacheKey(owner: String, hrCount: Int, hrMaxTs: Int, skinAnchorRaw: Double?,
                                streams: String,
                                // #1575: whether this day is the one that emits the PER-WINDOW HRV detail
                                // (`dayStart == nowLocalMidnight`). Now that an active trace no longer
                                // disables reuse, this has to invalidate: the night cached as "today" with
                                // its detailed trace becomes an ordinary night after midnight, and a fresh
                                // scan would emit only the one-line summary for it. Without this the reused
                                // night would keep replaying detail it is no longer entitled to — and the
                                // cache's whole promise is that a reused night is indistinguishable from a
                                // freshly-scored one. Costs one day's re-score per rollover, and only while
                                // a trace mode is on.
                                hrvWindowDetail: Bool) -> String {
        let anchor = skinAnchorRaw.map { String($0.bitPattern) } ?? "nil"
        return "\(owner)|\(hrCount):\(hrMaxTs):\(anchor):\(hrvWindowDetail ? "d" : "s")|\(streams)"
    }
}
