import XCTest
@testable import StrandAnalytics

/// `AnalyzeRecentDayCache.cacheKey` — the per-day reuse identity for `analyzeRecent`'s pass-1 loop.
/// Oracle for the Android `AnalyzeRecentDayCacheTest`; keep the two in lockstep on the invalidation rules
/// (the exact key STRING may differ across platforms — the cache is in-memory and per-platform — but the
/// set of changes that must / must not invalidate a reused day is a shared contract).
final class AnalyzeRecentDayCacheTests: XCTestCase {
    /// A settled night's other-stream witness (`WhoopStore.dayStreamFingerprint`) — opaque to the key, so
    /// these tests only need two values that differ.
    private let baseStreams = "s1|p0:0|r120000:1700000000|x0:0|o0:0|g86400:1700000000|z0:0|t0:0|e0:0"

    // Unchanged inputs → identical key → the day is reused.
    func testStableInputsReuse() {
        let a = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        let b = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        XCTAssertEqual(a, b)
    }

    // A new HR row (count moves) OR a later newest-ts must invalidate — the day changed.
    func testHrChangeInvalidates() {
        let base = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        let moreRows = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_001, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        let laterTs = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_060, streams: baseStreams, hrvWindowDetail: false)
        XCTAssertNotEqual(base, moreRows)
        XCTAssertNotEqual(base, laterTs)
    }

    // Multi-strap (4.0 + 5/MG): if a day's resolved owner flips between straps, the key must invalidate
    // EXPLICITLY — even in the astronomically-unlikely case that the two straps produced an identical
    // count+maxTs for the same window. The owner id is part of the key, so it never falsely reuses one
    // strap's scan for the other.
    func testDifferentOwnerInvalidates() {
        let whoop4 = AnalyzeRecentDayCache.cacheKey(owner: "whoop4-A", hrCount: 178_000, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        let whoop5 = AnalyzeRecentDayCache.cacheKey(owner: "whoop5-B", hrCount: 178_000, hrMaxTs: 1_700_000_000, streams: baseStreams, hrvWindowDetail: false)
        XCTAssertNotEqual(whoop4, whoop5)
    }

    /// #1575: the day that emits the per-window HRV DETAIL must not be reused as an ordinary night.
    ///
    /// An active trace no longer disables reuse, so the cached "today" carries a detailed HRV trace. After
    /// midnight that same night is an ordinary one and a fresh scan would emit only the one-line summary —
    /// replaying the detail would break the cache's whole promise, that a reused night is indistinguishable
    /// from a freshly-scored one. Folding the flag into the key costs one day's re-score per rollover, and
    /// only while a trace mode is on.
    ///
    /// Byte-parity twin of Kotlin `theHrvDetailDayIsNotReusedAsAnOrdinaryNight`.
    func testTheHrvDetailDayIsNotReusedAsAnOrdinaryNight() {
        let detail = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000,
                                                    hrMaxTs: 1_700_000_000,
                                                    streams: baseStreams, hrvWindowDetail: true)
        let summary = AnalyzeRecentDayCache.cacheKey(owner: "dev1", hrCount: 178_000,
                                                     hrMaxTs: 1_700_000_000,
                                                     streams: baseStreams, hrvWindowDetail: false)
        XCTAssertNotEqual(detail, summary, "the detail day must invalidate when it stops being today")
    }

    /// #29: a stream that is not HR moving must invalidate, even with the HR fingerprint frozen.
    ///
    /// A history offload delivers channels independently and drops offloaded HR rows that duplicate live
    /// ones (`ON CONFLICT DO NOTHING`), so a night scored once from HR alone can gain its R-R — or its
    /// respiration, SpO2, gravity, steps, skin temp, events, or a PPG-derived HR second — with this night's
    /// `hrCount`/`hrMaxTs` completely unmoved. Keyed on HR alone that said "reuse" and re-served the
    /// HRV-less scan for the rest of the session, force refreshes included.
    ///
    /// Byte-parity twin of Kotlin `aStreamArrivingAfterHrInvalidatesTheReusedNight`.
    func testAStreamArrivingAfterHrInvalidatesTheReusedNight() {
        // Same night, same HR rows — only the other-stream witness moved.
        let hrOnly = AnalyzeRecentDayCache.cacheKey(
            owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000,
            streams: "s1|p0:0|r0:0|x0:0|o0:0|g0:0|z0:0|t0:0|e0:0", hrvWindowDetail: false)
        let rrLanded = AnalyzeRecentDayCache.cacheKey(
            owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000,
            streams: "s1|p0:0|r120000:1700000000|x0:0|o0:0|g0:0|z0:0|t0:0|e0:0", hrvWindowDetail: false)
        XCTAssertNotEqual(hrOnly, rrLanded, "the night's R-R arrived — its cached scan has no HRV in it")
    }

    /// The other half of the same contract: a witness that did NOT move must still reuse. #29's fix must
    /// not turn every pass into a full re-score — that is the drain #1005 closed.
    func testUnchangedStreamWitnessStillReuses() {
        let a = AnalyzeRecentDayCache.cacheKey(
            owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000,
            streams: baseStreams, hrvWindowDetail: false)
        let b = AnalyzeRecentDayCache.cacheKey(
            owner: "dev1", hrCount: 178_000, hrMaxTs: 1_700_000_000,
            streams: baseStreams, hrvWindowDetail: false)
        XCTAssertEqual(a, b)
    }
}
