import Foundation
import WhoopProtocol
import WhoopStore
import StrandAnalytics

// MARK: - BackfillStoreWriting protocol

/// The async subset the Backfiller needs. Plain async protocol (not @MainActor) so both the
/// real WhoopStore actor and a @MainActor SpyBackfillStore in tests can satisfy it.
protocol BackfillStoreWriting: AnyObject {
    @discardableResult
    func insert(_ streams: Streams, deviceId: String) async throws
        -> (hr: Int, rr: Int, events: Int, battery: Int,
            spo2: Int, skinTemp: Int, resp: Int, gravity: Int)
    func enqueueRawBatch(_ meta: RawBatchMeta, frames: [[UInt8]]) async throws
    func setCursor(_ name: String, _ value: Int) async throws
    func cursor(_ name: String) async throws -> Int?
}

extension WhoopStore: BackfillStoreWriting {}

// MARK: - Backfiller

/// Historical-offload state machine (idle / backfilling).
///
/// Per-chunk local safe-trim invariant:
///   decode known → await insert (decoded durable) →
///   await enqueueRawBatch (raw durable) →
///   await setCursor(strap_trim) →
///   ackTrim (link-layer confirmed ack to strap)
///
/// A chunk is forgotten only after decoded AND raw are both locally durable AND the ack
/// (.withResponse) is link-layer confirmed. Never waits on the server.
@MainActor
final class Backfiller {
    /// (parsed frames, deviceClockRef, wallClockRef, sessionOldestUnix?, sessionNewestUnix?) → Streams.
    /// The trailing session-range markers are the strap's GET_DATA_RANGE oldest/newest for THIS sync
    /// (#547 session-relative gate); nil when the range isn't known yet (the absolute-only floor applies).
    typealias Extractor = ([ParsedFrame], Int, Int, DeviceFamily, Int?, Int?) -> Streams

    private let store: BackfillStoreWriting
    /// Device id offloaded chunks persist under. MUTABLE so a WHOOP↔WHOOP switch
    /// (BLEManager.setActiveDeviceId) re-attributes the next finishChunk persist immediately, rather
    /// than freezing the id captured at construction. Single-WHOOP never switches, so this stays
    /// "my-whoop" exactly as a `let` would have.
    var deviceId: String
    /// Confirms one HISTORY_END chunk to the strap. Carries both the trim cursor (= first u32
    /// of end_data, used for the `strap_trim` cursor) and the 8-byte `end_data` (= the raw
    /// HISTORY_END metadata.data[10:18]) that the high-freq-sync ack form requires verbatim.
    private let ackTrim: (_ trim: UInt32, _ endData: [UInt8]) -> Void
    /// #1635: one offload chunk's accepted-row counts, handed up so `BLEManager` can tally them per LINK.
    /// The offload is the only path that banks gravity/resp/skinTemp/SpO2/steps, so a link summary
    /// without it cannot tell an unbonded strap — which defers backfill — from a healthy one.
    private let onBankedOffload: (_ counts: (hr: Int, rr: Int, events: Int, battery: Int,
                                             spo2: Int, skinTemp: Int, resp: Int, gravity: Int)) -> Void
    private let extract: Extractor
    /// Research toggle. When false (DEFAULT) no raw frames are persisted — the chunk's
    /// decoded streams are still durable and the trim is still acked (decoded is the product of
    /// record). Injected for tests; backed by UserDefaults in the production init site.
    private let enableRawCapture: Bool

    /// The clock reference set by BLEManager when GET_CLOCK confirms (required for decoding).
    var clockRef: ClockRef?

    /// #547 SESSION-RELATIVE gate: the strap's own GET_DATA_RANGE oldest/newest banked-record markers for
    /// the CURRENT offload, set by BLEManager when the range reply lands. A record dated months outside this
    /// window is wandering-clock pollution even if it clears the absolute 2023-11 floor, so the ingest gate
    /// rejects it. nil (both) until the range is known — the gate then falls back to the absolute floor only,
    /// so behaviour is unchanged on the no-range / replay paths. Reset in `begin`.
    var sessionOldestUnix: Int?
    var sessionNewestUnix: Int?

    /// True while a historical offload session is active.
    private(set) var isBackfilling = false

    /// Buffered data frames for the current open chunk (between START and END).
    private var chunk: [[UInt8]] = []
    /// Whether a START has been received and we're accumulating a chunk.
    private var chunkOpen = false
    /// Strap family for the current offload, set at begin(). Drives family-aware frame parsing (WHOOP 5/MG
    /// records sit at +4 offsets vs WHOOP 4.0) and the end_data slice the ack needs. Captured at begin()
    /// rather than init so it's correct even if the Backfiller was constructed before the strap was known.
    private(set) var family: DeviceFamily = .whoop4

    /// Diagnostic sink (strap log). Surfaces historical records whose firmware layout we can't decode.
    private let log: ((String) -> Void)?
    /// Versions already reported this session, so the diagnostic logs each once (no spam).
    private var loggedUnmappedVersions: Set<Int> = []
    /// #1992: reject frames still allowed to hex-dump (see `hexDumpAllowance`).
    ///
    /// Deliberately NOT reset in `begin()`, for the same reason as `lastAckedTrim`: the thing being
    /// protected is the ROLLING LOG, which belongs to the process, not to one offload session. The
    /// auto-continue re-kicks up to 24 sessions per connection, so a per-session budget would allow
    /// 24 x 24 frames and flood the buffer exactly as before, which is the shape the reporter hit.
    private(set) var rejectHexBudget = Backfiller.rejectHexDumpBudget
    /// Reject frames seen this session, so the suppression line can say what it stopped showing.
    private var rejectFramesSeen = 0
    private var rejectHexSuppressedNoted = false

    /// Per-session persistence tally — the success-side observability the log forensics flagged as the
    /// blind spot (#150): we logged FAILURES (decoded-to-0) but never SUCCESSES, so a strap log couldn't
    /// tell a banking strap from a broken one. Reset at begin(); read by BLEManager at session end to emit
    /// #1008/#1118 PRE-STORAGE R-R census, accumulated across the session. `offered` is what the decoder
    /// handed over; `inserted` is what survived the store's ON CONFLICT key, so the gap is how much the
    /// primary key already absorbs. The per-second histogram sums per chunk, so a second split across two
    /// chunks is counted in both — a rounding artifact at chunk edges only, and the ratio below (exact
    /// sums over the exact span) is the number that decides emission-vs-ingest. Instrumentation only.
    private(set) var sessionRrOffered = 0
    private(set) var sessionRrInserted = 0
    private(set) var sessionRrSumMs = 0
    private(set) var sessionRrMinTs: Int?
    private(set) var sessionRrMaxTs: Int?
    private(set) var sessionRrHist = [0, 0, 0, 0]
    private(set) var sessionRrGapHist = [0, 0, 0, 0, 0, 0, 0, 0]
    private(set) var sessionRrFill = [0, 0, 0, 0]

    /// "persisted N rows (M with motion) across K night(s)". Nights are day-keys (ts / 86400).
    private(set) var sessionRowsPersisted = 0
    /// #42: set by `begin` when this session continues an auto-continue burst (#364) that already banked
    /// rows in an earlier session, so a trim=0xFFFFFFFF END here reads as "caught up", not "no history".
    /// Without it the fresh session's `sessionRowsPersisted` is 0 and the scary "charge to 100%" line
    /// false-fires on the empty tail of a sync that just offloaded real records.
    private(set) var continuedAfterRows = false
    /// #57: set true the moment ANY chunk's persist (decoded rows / reject archive / raw enqueue / trim
    /// cursor) fails this session. While set, `finishChunk` must NOT ack — not even a subsequent EMPTY END,
    /// which skips the insert and would otherwise advance the strap's trim PAST the held records-carrying
    /// chunks, freeing history we never stored. The offload stalls safely (strap keeps everything past the
    /// last GOOD ack); a fresh session (`begin`) clears it. Twin of the Android guard. Exposed read-only so
    /// the client can surface a "history isn't persisting" signal in the debug export (#57).
    private(set) var persistStalled = false
    private(set) var sessionMotionRows = 0
    /// #727: skin-temp samples banked this session. WHOOP 4.0 carries skin temp (and the raw SpO2 channel)
    /// ONLY in its full DSP sleep records; a strap banking HR/RR-only records reports 0 here even on a
    /// healthy-looking sync, so surfacing it makes "skin temp never appears" reports self-diagnosing.
    private(set) var sessionSkinTempRows = 0
    private(set) var sessionNightKeys: Set<Int> = []
    var sessionNights: Int { sessionNightKeys.count }

    /// #67 diag: the clock reference the offload ACTUALLY decoded with, captured on the first chunk of the
    /// session. Surfaces whether the stale-RTC timestamp correction (FIX #72's `correctedWall`) could even
    /// engage. `sessionUsedIdentityRef` = no clock correlation had landed when the first chunk decoded, so
    /// that decode fell back to an identity
    /// ref (device==wall==now) → clock offset 0 → correction OFF. On a WHOOP 4.0 whose RTC has reset, that
    /// silently stores the strap's stale (years-old) timestamps verbatim, so the night lands off the recent
    /// timeline and reads as "missed sleep". Paired with the persisted-nights DATE RANGE below, one strap
    /// log now shows both WHERE the rows landed and WHY. Reset in begin(). Log-only.
    ///
    /// #1598: read this WITH the family — it is family-agnostic on purpose (it records what the decode did),
    /// so it is `true` on EVERY 5/MG session, where identity is the correct ref rather than a fallback.
    /// `sessionClockDiagLine` is what applies that judgement; don't treat this flag alone as a fault.
    private(set) var sessionClockDevice: Int?
    private(set) var sessionClockWall: Int?
    private(set) var sessionUsedIdentityRef = false
    /// #1008: 1-based chunk counter for the per-chunk `hist clock` diag line, so a strap log can be read
    /// as a trajectory across one offload. Reset per session alongside the clock ref above.
    private var chunkIndex = 0
    /// Logged once per session when the strap reports trim=0xFFFFFFFF — the "no valid flash cursor"
    /// sentinel: it has no banked history to offload (a clock/charge state, not a decode bug).
    private var loggedNoCursor = false
    /// #1754: whether THIS session saw the trim=0xFFFFFFFF "no valid flash cursor" sentinel. Exposed so
    /// the empty-offload banner can distinguish the clock/charge state (no cursor — the existing copy is
    /// correct) from a strap that has a valid, advancing flash cursor but banks no sensor records (NOT a
    /// clock problem — points at the sensor front-end or power). Read-only from outside.
    var sawNoFlashCursor: Bool { loggedNoCursor }
    /// #773: logged once per session the first time a HISTORY_END's own timestamp is dated implausibly far
    /// in the FUTURE (a corrupt strap RTC). Distinct from #547's per-record drop tally: this fires on the
    /// chunk metadata's own clock, the earliest visible tell that the strap's RTC is bogus. Reset in begin().
    private var loggedFutureRtc = false

    /// #547: running count of historical records DROPPED this session for an implausible own-timestamp
    /// (a bad-clock strap — far-past / bogus-2027 / future-dated). Tallied across chunks and surfaced once
    /// at a session boundary so a clock-broken strap is visible in the strap log (observability only — the
    /// ingest gate already kept the garbage rows out of the DB).
    private(set) var sessionDroppedImplausible = 0

    /// #891 diagnostic: packet types this session's offload carried that the decoder has no rows for,
    /// folded across chunks. Each type is logged the FIRST time it appears — a 30k-record offload must not
    /// emit 30k lines — and the running total is what a later line can report. See
    /// `Streams.unhandledPacketTypes` for why this is not derivable from anything already logged: an
    /// unmapped type is dropped by the decoder AND excluded from the reject archive, so today it is
    /// invisible and the sync reports clean.
    private(set) var sessionUnhandledPacketTypes: [String: Int] = [:]

    /// #520 diagnostic: `dynamic_acceleration` folded across every chunk of this session, logged once at
    /// the session boundary. Session-scoped rather than per-chunk because a chunk is an arbitrary slice of
    /// an offload — a still-fraction only means something over a whole night's worth of records.
    private(set) var sessionDynAccel = Streams.DynAccelDiag()

    /// The trim cursor of the LAST chunk this Backfiller acked (durably persisted + confirmed to the
    /// strap). Survives across sessions on the same connection so the auto-continue gate (#364) can ask
    /// "did the offload actually advance the strap's trim this session?" — the spin-detector signal that
    /// stops it re-kicking forever when the cursor is frozen. nil until the first ack. NOT reset in
    /// `begin()` (it's a cross-session high-water mark, not a per-session tally).
    private(set) var lastAckedTrim: UInt32?

    /// Reject frames one connection may hex-dump (#1992). Three chunks worth at the per-chunk cap:
    /// enough distinct records to triangulate field offsets (v25 was mapped from 45, spread over many
    /// logs), while leaving room in a 2000-line rolling buffer for the lines that give the dump context.
    /// The complete records are always in the reject archive.
    static let rejectHexDumpBudget = 24

    /// #891: the dump line for the first frame of an unmapped packet type, or nil when this chunk holds
    /// no frame of that type.
    ///
    /// Pure and static so the SELECTION is pinnable: the census names a type, and this has to find the
    /// bytes that earned the name. Byte-identical to the Android line, which sources its hex from
    /// `StreamBatch.unhandledPacketSamples` because the Kotlin extractor is handed raw ByteArrays and can
    /// sample in place. Swift's extractor only sees `ParsedFrame`s whose `rawHex` is empty on the ingest
    /// fast path (`collectFields: false`, D#969), so the bytes have to be zipped back in here.
    /// Takes `typeNames` rather than the `ParsedFrame`s they came from: the selection only needs the
    /// name, and `ParsedFrame`'s memberwise init is internal to WhoopProtocol, so a StrandTests case
    /// cannot build one. A helper that cannot be called from its own test is not a testable helper.
    static func unmappedTypeDumpLine(typeName: String, frames: [[UInt8]],
                                     typeNames: [String]) -> String? {
        guard let raw = zip(frames, typeNames).first(where: { $0.1 == typeName })?.0 else { return nil }
        let hex = raw.map { String(format: "%02x", $0) }.joined()
        var line = "Backfill: unmapped type \(typeName) first frame \(raw.count)B: \(hex)"
        // The R16 ECG layout is mapped now (#891), so say what the record HOLDS rather than only
        // carrying its bytes to someone who can map it. This dump is the one channel that reaches a
        // reporter, and 3168 characters of hex cannot answer "did my reading record anything". Counts
        // and flags only, never samples: a banked R16 is a recording of the wearer's heart.
        if let r16 = Whoop5Ecg.r16SummaryLine(raw) { line += " | \(r16)" }
        return line
    }

    /// How many reject frames this chunk may hex-dump, given what the session has already spent (#1992).
    ///
    /// The dump is the only channel carrying an unmapped layout's raw bytes to someone who can map it,
    /// and it was bounded PER CHUNK with no session budget. On the straps it exists for that defeats
    /// itself: a strap rejecting ~25 records per chunk, across many chunks and many sessions per
    /// connection, emits 8 long hex lines each time, floods the 2000-line rolling log, and evicts its own
    /// earlier dumps along with the context needed to read them.
    ///
    /// Pure, so the arithmetic is testable without a Backfiller. Kotlin twin: `hexDumpAllowance`.
    static func hexDumpAllowance(_ rejectedCount: Int, _ budgetRemaining: Int,
                                 perChunkCap: Int = 8) -> Int {
        max(0, min(rejectedCount, perChunkCap, budgetRemaining))
    }

    /// Distinct historical layout versions logged this session. Unlike `loggedUnmappedVersions` (which
    /// only fires for layouts NOOP can't decode), this surfaces the layout on a HEALTHY sync too, so a
    /// shared strap log always reveals what the strap emits (v18/v24/v25/v26). Mirrors the Android
    /// Backfiller (PR #241, ryanbr); reset per session in `begin`.
    private var loggedLayoutVersions: Set<Int> = []

    /// SpO2 RE dump (PR #945, reimplemented): how many full-record dumps this session emitted, bounded by
    /// `Spo2ReTrace.maxSamples`. Session-scoped so the cap spans chunks; reset per session in `begin`.
    private var spo2Dumped = 0

    /// SpO2 RE dump: how many records this session dumped for each layout version, so one layout cannot
    /// spend the whole session budget. Key -1 buckets a record whose `hist_version` did not decode.
    /// Session-scoped alongside `spo2Dumped`; reset in `begin`. Twin of the Android `spo2DumpedByVersion`.
    private var spo2DumpedByVersion: [Int: Int] = [:]

    /// SpO2 RE dump: records EXAMINED this session, bounded by `Spo2ReTrace.maxExamined`. Applied here so
    /// both platforms examine the same frames and dump the same records. Twin of Android `spo2Examined`.
    private var spo2Examined = 0

    /// Durably archives undecodable record frames BEFORE the trim ack (#77 / #91). Returns true once
    /// the bytes are safe (written OR cap-reached — either way the chunk may be acked) and false on a
    /// genuine write failure, in which case `finishChunk` holds the cursor/ack so the strap re-sends.
    /// nil in non-production inits (tests/preview) → archiving is skipped and acks proceed as before.
    private let rejectedSink: ((_ frames: [[UInt8]], _ trim: UInt32, _ family: DeviceFamily) -> Bool)?
    /// Per-chunk outcome hook (#77 family): (didDecodeSensorRows, wasConsoleOnly). Lets BLEManager
    /// tally a session so a COMPLETED-but-empty offload (all console, no sensor records) can tell the
    /// user their strap isn't banking, without false-positiving a normal caught-up sync.
    private let onChunk: ((_ decoded: Bool, _ console: Bool) -> Void)?

    /// Connection & Sync test mode (Test Centre): the cheap gate + tagged sink for the .connection
    /// diagnostic lines (offload progress / firmware layout / trim sentinel). `connectionActive` is one
    /// UserDefaults bool read; we ALWAYS check it BEFORE building any connection line, so the Backfiller
    /// pays nothing when the mode is off. `connectionLog` appends the already-built line tagged .connection.
    /// Both default inert (always-off / nil) so tests + non-prod inits get the byte-identical untraced path.
    private let connectionActive: () -> Bool
    private let connectionLog: ((String) -> Void)?
    /// UNIVERSAL clock-drift wiring (RTC cluster): banks the strap's historical record-layout version
    /// (hist_version) onto LiveState so the export assembler's universal clock-drift line is firmware-aware
    /// on EVERY export, not only in Connection mode. Called UNCONDITIONALLY (it is observability, not gated)
    /// once per distinct layout this session. Default nil (inert) so tests / non-prod inits are untouched.
    private let firmwareLayout: ((Int) -> Void)?

    init(store: BackfillStoreWriting,
         deviceId: String,
         ackTrim: @escaping (_ trim: UInt32, _ endData: [UInt8]) -> Void,
         onBankedOffload: @escaping (_ counts: (hr: Int, rr: Int, events: Int, battery: Int,
                                                spo2: Int, skinTemp: Int, resp: Int,
                                                gravity: Int)) -> Void = { _ in },
         enableRawCapture: Bool = false,
         log: ((String) -> Void)? = nil,
         rejectedSink: ((_ frames: [[UInt8]], _ trim: UInt32, _ family: DeviceFamily) -> Bool)? = nil,
         onChunk: ((_ decoded: Bool, _ console: Bool) -> Void)? = nil,
         connectionActive: @escaping () -> Bool = { false },
         connectionLog: ((String) -> Void)? = nil,
         firmwareLayout: ((Int) -> Void)? = nil,
         // The default (prod) Extractor reads the opt-in HR-from-PPG sub-lag interpolation flag (Test Centre →
         // Experimental algorithms) at decode time and threads it into the pure decoder, so the pure package
         // never reaches for UserDefaults. Default OFF = byte-identical to today. Tests inject their own seam.
        extract: @escaping Extractor = { extractHistoricalStreams($0, deviceClockRef: $1, wallClockRef: $2,
                                                                    family: $3,
                                                                    sessionOldestUnix: $4, sessionNewestUnix: $5,
                                                                    subLagInterp: PuffinExperiment.ppgHrSubLagInterpEnabled) }) {
        self.store = store
        self.deviceId = deviceId
        self.ackTrim = ackTrim
        self.onBankedOffload = onBankedOffload
        self.enableRawCapture = enableRawCapture
        self.log = log
        self.rejectedSink = rejectedSink
        self.onChunk = onChunk
        self.connectionActive = connectionActive
        self.connectionLog = connectionLog
        self.firmwareLayout = firmwareLayout
        self.extract = extract
    }

    /// Emit one Connection & Sync test-mode line iff the mode is on. The cheap `connectionActive()` gate is
    /// checked BEFORE `build()` runs, so the line string is never constructed when the mode is off (the
    /// @autoclosure defers it). Diagnostic only - it never changes the offload path.
    private func emitConnection(_ build: @autoclosure () -> String) {
        guard connectionActive(), let connectionLog else { return }
        connectionLog(build())
    }

    /// Called by BLEManager when the strap signals a historical offload is beginning.
    /// chunkOpen starts TRUE: the high-freq-sync biometric replay streams records immediately and
    /// sends one HISTORY_START then repeated HISTORY_ENDs, so we must accumulate from the outset.
    func begin(family: DeviceFamily, continuedAfterRows: Bool = false) {
        self.family = family
        self.continuedAfterRows = continuedAfterRows
        isBackfilling = true
        persistStalled = false   // #57: fresh session starts un-stalled
        chunk.removeAll(keepingCapacity: true)
        chunkOpen = true
        sessionRowsPersisted = 0
        sessionRrOffered = 0
        sessionRrInserted = 0
        sessionRrSumMs = 0
        sessionRrMinTs = nil
        sessionRrMaxTs = nil
        sessionRrHist = [0, 0, 0, 0]
        sessionRrGapHist = [0, 0, 0, 0, 0, 0, 0, 0]
        sessionRrFill = [0, 0, 0, 0]
        sessionMotionRows = 0
        sessionSkinTempRows = 0
        sessionNightKeys.removeAll(keepingCapacity: true)
        sessionClockDevice = nil          // #67: re-capture the decode clock ref for this session
        sessionClockWall = nil
        sessionUsedIdentityRef = false
        chunkIndex = 0
        loggedNoCursor = false
        loggedFutureRtc = false
        sessionDroppedImplausible = 0
        sessionUnhandledPacketTypes = [:]   // #891: a second offload must re-log its first sighting
        sessionDynAccel = Streams.DynAccelDiag()
        loggedLayoutVersions.removeAll(keepingCapacity: true)
        spo2Dumped = 0
        spo2DumpedByVersion = [:]
        spo2Examined = 0
        // #547: the range markers belong to a connection's GET_DATA_RANGE, which BLEManager re-sets per
        // connect; clear them here so a fresh session never reuses a previous strap's window. BLEManager
        // re-publishes them as soon as the range reply arrives.
        sessionOldestUnix = nil
        sessionNewestUnix = nil
    }

    /// Feed one raw BLE frame into the state machine. May trigger async store operations.
    func ingest(_ frame: [UInt8]) async {
        switch classifyHistoricalMeta(parseFrame(frame, family: family)) {
        case .start:
            isBackfilling = true
            chunk.removeAll(keepingCapacity: true)
            chunkOpen = true
        case .end(let unix, let trim):
            await finishChunk(unix: unix, trim: trim, endFrame: frame)
        case .complete:
            isBackfilling = false
            chunk.removeAll(keepingCapacity: true)
            chunkOpen = false
        case .other:
            if chunkOpen { chunk.append(frame) }
        }
    }

    /// The 8-byte `end_data` the high-freq-sync ack requires: metadata.data[10:18].
    /// metadata.data begins at frame[7] (after [type,seq,cmd]), so end_data = frame[17:25].
    /// trim cursor = the first u32 of end_data (data[10:14]). Returns nil if the frame is too
    /// short to contain the field (shouldn't happen for a real HISTORY_END, which is >=14 data
    /// bytes, but guards against a malformed frame).
    static func endData(from frame: [UInt8], family: DeviceFamily) -> [UInt8]? {
        // metadata.data begins at frame[7] (WHOOP4) / frame[11] (WHOOP5, the +4 puffin envelope); the
        // ack's end_data = data[10:18] → frame[17:25] (WHOOP4) or frame[21:29] (WHOOP5). The WHOOP5 slice
        // is verified on a real HISTORY_END (trim=112193 = frame[21..25]) in Whoop5HistoricalTests.
        let start = family == .whoop5 ? 21 : 17
        guard frame.count >= start + 8 else { return nil }
        return Array(frame[start..<(start + 8)])
    }

    /// Pure per-chunk persistence tally (#150). `rows` = biometric rows actually inserted (HR, R-R, SpO2,
    /// skin-temp, resp, gravity — battery/events are housekeeping, not biometric history). `motion` =
    /// gravity rows (the sleep-critical signal). `nights` = the distinct day-keys (ts / 86400) the chunk's
    /// records covered. Summed across a session by finishChunk to drive the success summary line.
    nonisolated static func chunkTally(
        counts: (hr: Int, rr: Int, events: Int, battery: Int, spo2: Int, skinTemp: Int, resp: Int, gravity: Int),
        timestamps: [Int]
    ) -> (rows: Int, motion: Int, nights: Set<Int>) {
        let rows = counts.hr + counts.rr + counts.spo2 + counts.skinTemp + counts.resp + counts.gravity
        return (rows, counts.gravity, Set(timestamps.map { $0 / 86400 }))
    }

    /// The one-line session success summary (#150) — the success-side log that never existed. Returns nil
    /// when nothing persisted (so a console-only / caught-up session stays quiet and the existing
    /// empty-banking diagnostics speak instead).
    nonisolated static func sessionSummaryLine(rows: Int, motion: Int, skinTemp: Int, nights: Int) -> String? {
        guard rows > 0 else { return nil }
        return "Backfill: session persisted \(rows) rows (\(motion) with motion, \(skinTemp) skin-temp) across \(nights) night(s)."
    }

    /// #1008/#1118: the session's PRE-STORAGE R-R census. `ratio` is beat-time per second of wall time
    /// over the whole session — above 1.0 is physically impossible, and because it is measured on what the
    /// DECODER produced it separates an emission/decode defect (ratio already high here) from an ingest
    /// one (ratio ~1 here while the stored night still reads high). nil when the session banked no R-R.
    func sessionRrEmissionLine() -> String? {
        guard sessionRrOffered > 0, let lo = sessionRrMinTs, let hi = sessionRrMaxTs else { return nil }
        let span = max(hi - lo + 1, 1)
        let ratio = Double(sessionRrSumMs) / 1000.0 / Double(span)
        let r = RrEmissionStats.Result(secondsWithRr: sessionRrHist.reduce(0, +),
                                       intervals: sessionRrOffered, sumRrMs: sessionRrSumMs,
                                       spanSec: span, ratio: ratio, perSecond: sessionRrHist,
                                       gapHist: sessionRrGapHist, fill: sessionRrFill)
        return RrEmissionStats.logLine(path: "historical", offered: sessionRrOffered,
                                       inserted: sessionRrInserted, r)
    }

    /// #67 diag: the persisted-nights DATE RANGE plus the offload's effective clock state — the two facts
    /// the summary above omits. `nightKeys` are UTC day-keys (ts / 86400); their min/max are the day(s) the
    /// rows LANDED on. When those days sit years in the past while the clock ref reads ~now (an identity
    /// fallback, or an in-sync ref on a strap that banked stale), the night is misdated off the recent
    /// timeline — the "missed sleep" signature (#67). Returns nil when nothing landed. Log-only, pure.
    nonisolated static func sessionClockDiagLine(nightKeys: Set<Int>,
                                                 device: Int?, wall: Int?, usedIdentityRef: Bool,
                                                 family: DeviceFamily) -> String? {
        guard let lo = nightKeys.min(), let hi = nightKeys.max() else { return nil }
        let day: (Int) -> String = { key in
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX")   // fixed Gregorian yyyy — not the device calendar
            f.dateFormat = "yyyy-MM-dd"
            f.timeZone = TimeZone(identifier: "UTC")
            return f.string(from: Date(timeIntervalSince1970: Double(key) * 86_400))
        }
        let range = lo == hi ? day(lo) : "\(day(lo))…\(day(hi))"
        var line = "Backfill: rows landed on \(range)"
        if let device, let wall {
            let offset = wall - device
            let days = offset / 86_400
            if usedIdentityRef && family == .whoop5 {
                // #1598: identity is the DESIGNED ref for a 5/MG — its records carry real-unix seconds, so
                // offset 0 is correct and there is nothing to correct FOR. Labelling it "IDENTITY fallback"
                // made every healthy 5/MG log look like the #700 misdating bug.
                line += " · clock ref: identity - correct for 5/MG (records carry real-unix timestamps, no correlation needed)"
            } else if usedIdentityRef {
                line += " · clock ref: IDENTITY fallback (no clock correlation at decode) - stale-record correction OFF"
            } else if abs(offset) > 86_400 {
                line += " · strap clock \(days >= 0 ? "\(days)d behind" : "\(-days)d ahead") wall - correction engaged"
            } else {
                line += " · clock ref in sync"
            }
        }
        return line
    }

    /// The trim=0xFFFFFFFF sentinel line (#783). 0xFFFFFFFF means two different things depending on whether
    /// THIS run already banked rows. On the first end of a fresh offload it's the "no valid flash cursor"
    /// state (no banked history, a clock/charge problem). But the #364 auto-continuation re-kicks
    /// SEND_HISTORICAL after a run that DID persist rows, and the next end then carries 0xFFFFFFFF to mean
    /// "caught up, nothing left past the last trim", NOT "no history". Emitting the alarming "fully charge
    /// it" line there falsely scared users whose strap had just synced fine. So pick by `rowsPersisted`:
    /// > 0 gives a neutral caught-up line; 0 gives the genuine no-history guidance. Pure so a fixture pins both.
    nonisolated static func noCursorLine(rowsPersisted: Int, continuedAfterRows: Bool = false) -> String {
        if rowsPersisted > 0 {
            return "Backfill: reached the end of available history (trim=0xFFFFFFFF) - caught up after persisting \(rowsPersisted) row(s) this run. Nothing more to offload."
        }
        // #42: the empty tail of an auto-continue burst (#364) that banked rows in an EARLIER session. The
        // strap synced fine — this pass just confirms we're caught up — so DON'T false-alarm "no banked
        // history / charge to 100%".
        if continuedAfterRows {
            return "Backfill: reached the end of available history (trim=0xFFFFFFFF) - caught up; the strap handed over its banked history earlier this sync. Nothing more to offload."
        }
        return "Backfill: strap reported no flash cursor (trim=0xFFFFFFFF) - it has no banked history to offload. This is a clock/charge state on the strap, not a decode problem; fully charge it and reconnect so it starts banking."
    }

    /// #773: how far ahead of the wall clock a HISTORY_END's own timestamp may sit before we call the strap
    /// RTC corrupt. The strap RTC and the phone normally agree within seconds; a genuine offload is always
    /// dated in the PAST (it's banked history). A timestamp dated days into the FUTURE can only be a corrupt
    /// strap clock. Generous (1 day) so ordinary skew or a timezone confusion never trips it.
    nonisolated static let futureRtcToleranceSeconds = 86_400

    /// #773: is this HISTORY_END timestamp an implausible FUTURE date (a corrupt strap RTC)? `endUnix` and
    /// `wallNowUnix` are unix seconds in the same wall domain. Pure so a fixture pins the boundary.
    nonisolated static func isCorruptFutureRtc(endUnix: Int, wallNowUnix: Int) -> Bool {
        endUnix > wallNowUnix + futureRtcToleranceSeconds
    }

    /// #773: the recovery-hint line for a corrupt future-dated strap RTC. Names the cause plainly (the
    /// strap's clock, not a NOOP bug) and gives the fix (charge + reconnect re-syncs the RTC). Byte-identical
    /// to the Android twin. No em-dash (project rule).
    nonisolated static func futureRtcLine(endUnix: Int, wallNowUnix: Int) -> String {
        let aheadDays = max(0, (endUnix - wallNowUnix)) / 86_400
        return "Backfill: the strap reported a record dated about \(aheadDays) day(s) in the FUTURE - its clock (RTC) is corrupt, not a NOOP problem. Those records can't be filed onto the right day. Fully charge the strap to 100% and reconnect so it re-syncs its clock; if it persists, forget and re-pair the strap."
    }

    /// #1683: how far BEHIND the wall clock the strap's newest stored record may sit before a sync that
    /// banked nothing is worth explaining. Two days, not one: a strap left off-wrist overnight is ordinary,
    /// and this line only ever accompanies a completed offload that banked nothing anyway.
    nonisolated static let staleRecordToleranceSeconds = 2 * 86_400

    /// Is the strap's newest stored record far enough in the past to be worth naming? A nil or
    /// non-positive value is not a date and never qualifies.
    nonisolated static func isStaleNewestRecord(newestUnix: Int?, wallNowUnix: Int) -> Bool {
        guard let newestUnix, newestUnix > 0 else { return false }
        return newestUnix <= wallNowUnix - staleRecordToleranceSeconds
    }

    /// #1683: the counterpart `futureRtcLine` never had. A strap that stopped banking weeks ago and one
    /// that is simply caught up produce the SAME "banked no sensor history" line today, so neither the user
    /// nor anyone reading their log can tell them apart. #1541 stayed open and vague for exactly that
    /// reason.
    ///
    /// Deliberately states the FACT and lets the condition carry the interpretation. A newest record two
    /// weeks old means the strap stopped recording IF it was being worn; if it sat in a drawer, the same
    /// number is unremarkable. Asserting a corrupt RTC here would claim more than the data supports, which
    /// is how this area has misled people before.
    ///
    /// It also says the part the existing advice omits: NOOP re-sends SET_CLOCK on every connect, so
    /// "charge it" alone has already been retried every session.
    ///
    /// Byte-identical to the Android twin. No em-dash (project rule).
    nonisolated static func staleRecordLine(newestUnix: Int, wallNowUnix: Int) -> String {
        let ageDays = max(0, wallNowUnix - newestUnix) / 86_400
        return "Backfill: this sync banked nothing and the strap's newest stored record is about \(ageDays) day(s) old. If you have worn it since then, it has stopped saving history to its flash. NOOP already re-sends the clock on every connect, so charging alone may not be enough: charge to 100% and reconnect, then use Restart strap in Devices, and if that does not help forget and re-pair. If the official WHOOP app is also missing these days, the strap is the cause and not NOOP."
    }


    /// #1683: the same honesty as `staleRecordLine`, for the message the user actually READS.
    ///
    /// The standing banner says "fully charge it to 100%, then reconnect, and it should start banking
    /// again". It omits the one fact that makes the situation legible - how long the strap has been
    /// silent - and it PROMISES a recovery that has already failed every session for weeks, because NOOP
    /// re-sends SET_CLOCK on every connect and the charge advice has therefore been retried all along. A
    /// banner that keeps promising something that keeps not happening teaches people to distrust the app
    /// rather than their strap.
    ///
    /// Byte-identical to the Android twin. Not localized, matching the sibling `lastSyncError` copy on
    /// both platforms; localizing that surface is its own change. No em-dash (project rule).
    /// ponytail: lastSyncError family unlocalized; localize as a group.
    /// #1754: the empty-offload banner from the ACTUAL state, so it never blames the clock when this
    /// connect's GET_CLOCK correlated. Three facts, each with its own next action:
    /// - `clockCorrelated`: the strap answered GET_CLOCK this connect (not the #700 derived fallback);
    /// - `noFlashCursor`: the strap reported trim=0xFFFFFFFF (no valid flash cursor);
    /// - `staleNewest`: its newest stored record is old (dates the silence).
    nonisolated static func emptyOffloadBanner(clockCorrelated: Bool, noFlashCursor: Bool,
                                               staleNewest: Int?, wallNowUnix: Int) -> String {
        if let newest = staleNewest {
            guard clockCorrelated else { return staleRecordBanner(newestUnix: newest, wallNowUnix: wallNowUnix) }
            let ageDays = max(0, wallNowUnix - newest) / 86_400
            return "Newest saved record is \(ageDays) day(s) old. Clock is fine (checked just now). Charge to 100% and reconnect; still stuck → Restart strap in Devices, then share a strap log."
        }
        if noFlashCursor {
            return clockCorrelated ? noFlashCursorClockOKBanner : noFlashCursorBanner
        }
        return noSensorRecordsBanner
    }

    /// #1754: a GET_CLOCK answer counts as "clock set" only within a day of the host clock.
    nonisolated static func clockReplyIsSet(deviceUnix: Int, hostUnix: Int) -> Bool {
        abs(deviceUnix - hostUnix) <= 86_400
    }

    /// #1754: no flash cursor, but the clock answered and is set, so the clock advice would mislead.
    nonisolated static let noFlashCursorClockOKBanner =
        "Synced, but the strap had no stored history yet. Clock is fine (checked just now). Wear it an hour and sync again; still empty → share a strap log."

    nonisolated static func staleRecordBanner(newestUnix: Int, wallNowUnix: Int) -> String {
        let ageDays = max(0, wallNowUnix - newestUnix) / 86_400
        return "Synced, but your strap handed over no stored history, and its newest saved record is about \(ageDays) day(s) old. If you have been wearing it since then, it has stopped saving to flash. Charge it to 100% and reconnect; NOOP already re-sets its clock every connect, so if that does not help, try Restart strap in Devices, then forget and re-pair. If the official WHOOP app is missing these days too, the strap is the cause and not NOOP."
    }

    /// #1754: the banner for an empty offload whose flash cursor is VALID and ADVANCING — the strap is
    /// writing pages but banking no sensor records, so the clock/charge advice does not apply. The
    /// cause points at the sensor front-end or power state, not the RTC. Byte-identical to the Android
    /// twin (`Backfiller.noSensorRecordsBanner`). Not localized, matching the sibling `lastSyncError`
    /// copy on both platforms; localizing that surface is its own change. No em-dash (project rule).
    nonisolated static let noSensorRecordsBanner =
        "Synced, but your strap handed over no sensor records - only its diagnostic output. The strap's flash cursor is valid and advancing, so this is not a clock problem; it points at the sensor front-end or power state. If this persists across reconnects, please share a strap log so the cause can be identified."

    /// #1754: the banner for an empty offload whose flash cursor is the 0xFFFFFFFF sentinel — the strap
    /// has no banked history at all, the clock/charge advice IS correct. Kept as a constant so the two
    /// banners stay side by side and the caller's branch reads as a choice between two named states.
    /// Byte-identical to the Android twin (`Backfiller.noFlashCursorBanner`).
    nonisolated static let noFlashCursorBanner =
        "Synced, but your strap had no stored history to hand over - only its diagnostic output. This usually means its clock has lost sync, so it isn't saving data to flash. Fully charge it to 100%, then reconnect, and it should start banking again."

    /// Commit one HISTORY_END chunk: (persist decoded → enqueueRaw when present) → setCursor → ackTrim.
    /// Early-returns on any throw to preserve the safe-trim invariant.
    ///
    /// CRITICAL: high-freq-sync sends ONE HISTORY_START then REPEATED HISTORY_ENDs (a chunk-close
    /// every ~50 records). So we must ack EVERY end and keep accumulating afterwards — NOT close
    /// the chunk after the first. We snapshot+clear the accumulated frames but leave `chunkOpen`
    /// TRUE so the records following this END become the next chunk. An END with no accumulated
    /// records is still acked (it advances the strap's trim) — that's how the offload progresses.
    /// `endFrame` carries the 8-byte `end_data` the ack requires.
    /// The pure decode result of one offload chunk, produced OFF the main actor (see finishChunk).
    private struct DecodedChunk {
        let parsed: [ParsedFrame]
        let decoded: Streams
        let rejected: [[UInt8]]
    }

    private func finishChunk(unix: UInt32, trim: UInt32, endFrame: [UInt8]) async {
        guard let endData = Backfiller.endData(from: endFrame, family: family) else { return }

        // #773: corrupt future-RTC detection. A HISTORY_END carries the strap's own clock; a genuine offload
        // is always PAST-dated (it's banked history), so an end dated days into the future can only be a
        // corrupt strap RTC. Surface it ONCE per session with a recovery hint so the cause (the strap clock,
        // not a NOOP bug) is named and the fix (charge + reconnect re-syncs the RTC) is given. Observability
        // only - the ack still proceeds and the #547 ingest gate already keeps the bad-dated rows out of the
        // DB. The 0xFFFFFFFF sentinel above is a different state (it isn't a real date), so skip it here.
        if trim != 0xFFFFFFFF, !loggedFutureRtc {
            let wallNow = Int(Date().timeIntervalSince1970)
            if Backfiller.isCorruptFutureRtc(endUnix: Int(unix), wallNowUnix: wallNow) {
                loggedFutureRtc = true
                log?(Backfiller.futureRtcLine(endUnix: Int(unix), wallNowUnix: wallNow))
            }
        }

        let frames = chunk
        chunk.removeAll(keepingCapacity: true)   // next records accumulate into the next chunk

        if !frames.isEmpty {
            // type-47 HISTORICAL_DATA carries its OWN real-unix timestamp — extractHistoricalStreams
            // ignores the clock offset for it — so the historical offload does NOT need GET_CLOCK.
            // If the (device,wall) correlation isn't established yet (e.g. GET_CLOCK silent), fall back
            // to an identity ref (device==wall==now): the offset math becomes a no-op, type-47 still
            // decodes to correct wall time, and we can persist + ack + upload. The correlation is only
            // truly required to map REALTIME (type-40/43) device-epoch timestamps, never in a hist chunk.
            let ref = clockRef ?? { let now = Int(Date().timeIntervalSince1970); return ClockRef(device: now, wall: now) }()
            // #67 diag: remember the ref (and whether it was the identity fallback) for the session summary,
            // so a strap log shows whether stale-RTC correction could engage. Captured on the first chunk.
            if sessionClockDevice == nil {
                sessionClockDevice = ref.device
                sessionClockWall = ref.wall
                sessionUsedIdentityRef = (clockRef == nil)
            }
            // PERF (2026-07-03): the heavy decode — parseFrame ×N, extractHistoricalStreams, and the
            // reject-classifier's SECOND full parse — runs OFF the main actor so a long history offload no
            // longer freezes the UI (was ~54K parseFrame calls on main for a 27K-row import). Pure functions
            // only; every @Published write, the store insert, and the ack/cursor sequence below stay on the
            // main actor in the SAME order, so the persist→archive→cursor→ack trim-safety is untouched.
            let fam = family
            let dev = ref.device, wall = ref.wall
            let oldest = sessionOldestUnix, newest = sessionNewestUnix
            let extractFn = extract   // keep the injected Extractor seam (tests override it); prod == extractHistoricalStreams
            let d = await Task.detached(priority: .utility) { () -> DecodedChunk in
                let parsed = frames.map { parseFrame($0, family: fam) }
                let decoded = extractFn(parsed, dev, wall, fam, oldest, newest)
                let rejected = rejectedHistoricalRecords(frames, family: fam)
                return DecodedChunk(parsed: parsed, decoded: decoded, rejected: rejected)
            }.value
            let parsed = d.parsed
            // #1008: per-chunk clock basis + R-R packing. The session summary logs only the FIRST chunk's
            // correlation, which cannot show the offset moving across a long offload nor separate "the same
            // beats arrived twice" from "one record stamped 8 intervals on one second". Log-only.
            chunkIndex += 1
            if let l = ChunkClockDiag.line(chunk: chunkIndex,
                                           deviceClockRef: ref.device,
                                           wallClockRef: ref.wall,
                                           rrTimestamps: d.decoded.rr.map(\.ts)) {
                log?(l)
            }
            // Observability (PR #241): log which layout this strap emits on a HEALTHY sync too — the
            // unmapped-version path below only fires for layouts NOOP can't decode, so a normal log
            // never revealed v18/v24/v25/v26. Once per distinct layout this session.
            if let v = parsed.lazy.compactMap({ $0.parsed["hist_version"]?.intValue }).first,
               loggedLayoutVersions.insert(v).inserted {
                log?("Backfill: historical records use layout v\(v)")
                // UNIVERSAL clock-drift: bank the layout so the export's universal clock-drift line is
                // firmware-aware on every export (not only Connection mode). Unconditional observability.
                firmwareLayout?(v)
                // Connection test mode: the firmware layout as a compact tagged line. Gated zero-cost.
                //
                // "Decodable" is asked of `historicalLayoutSupport`, the same function the #1992 line
                // below uses, rather than of a second field list. It used to be that field list, and
                // #2847 made the two contradict each other: a layout can now decode into its own stream
                // while carrying none of the three named signals, so the line would print
                // "UNMAPPED (no motion/HR decoded)" for v16 while the line below reported that NOOP
                // decodes and stores it. One function means they cannot disagree again.
                emitConnection({
                    let carries = parsed.contains {
                        $0.parsed["heart_rate"] != nil || $0.parsed["gravity_x"] != nil
                            || $0.parsed["ppg_waveform"] != nil
                    }
                    let support = historicalLayoutSupport(version: v, family: family,
                                                          hasHeartRate: carries, hasGravity: false,
                                                          hasPpgWaveform: false)
                    return ConnectionTrace.firmwareLine(version: v, decodable: support != .unmapped)
                }())
            }
            // SpO2 RE dump (PR #945, reimplemented): while the Connection test mode is on, dump a few FULL
            // historical records + their mapped raw SpO2 channels so an offline pass can tell whether the
            // strap banks a COMPUTED SpO2 (a byte tracking the WHOOP app's nightly %) vs only the raw
            // red/IR ADC we already decode. Log-only and bounded per session across chunks (`spo2Dumped`,
            // reset in begin); zero-cost when the mode is off (one Bool short-circuit). Only genuine
            // historical records (a decoded `unix`) spend the sample budget - the strap's type-50 console
            // frames carry no record bytes to correlate. Records dump whether or not they carry SpO2
            // channels, so "nothing banked" is provable too. Never a user-facing number (never-fabricate;
            // the #194 lesson). Twin of the Android Backfiller emit.
            if spo2Dumped < Spo2ReTrace.maxSamples, spo2Examined < Spo2ReTrace.maxExamined,
               connectionActive(), let connectionLog {
                for (raw, p) in zip(frames, parsed) where spo2Dumped < Spo2ReTrace.maxSamples {
                    if spo2Examined >= Spo2ReTrace.maxExamined { break }
                    spo2Examined += 1
                    guard let unix = p.parsed["unix"]?.intValue else { continue }
                    // Stratify by layout: without this the first chunk's dominant layout eats the whole
                    // budget and the rare, still-unmapped one never gets a frame. See `maxPerVersion`.
                    let ver = p.parsed["hist_version"]?.intValue ?? -1
                    let dumpedForVer = spo2DumpedByVersion[ver] ?? 0
                    if dumpedForVer >= Spo2ReTrace.maxPerVersion { continue }
                    connectionLog(Spo2ReTrace.recordLine(
                        frame: raw,
                        version: p.parsed["hist_version"]?.intValue,
                        unix: unix,
                        red: p.parsed["spo2_red"]?.intValue,
                        ir: p.parsed["spo2_ir"]?.intValue,
                        skinRaw: p.parsed["skin_temp_raw"]?.intValue))
                    spo2DumpedByVersion[ver] = dumpedForVer + 1
                    spo2Dumped += 1
                }
            }
            // Diagnostic (#1992, was #30): a historical record whose firmware version we have no field map
            // for bails out of decode entirely — no HR, no R-R, no GRAVITY — so sleep (which is gravity/
            // motion-driven) can never be computed from it, even though the offload "completes". Surface
            // each unmapped version once so the user's strap log reveals what their firmware emits.
            //
            // TWO facts, not one (#1992). Whether the layout decodes is asked of the 5/MG dispatch table;
            // whether the record carries anything scoreable stays the field test. The single old line said
            // "doesn't decode yet" for both, which was wrong for v20 — and simply suppressing it there
            // would have dropped the half that IS true, leaving a user with unstaged nights and nothing
            // in the log saying why. See `historicalLayoutSupport` and its tests.
            //
            // Asked of the LAYOUT, not of one record. The conclusion is about a firmware layout, so it is
            // taken over every record of that version in the chunk: a layout counts as carrying a signal
            // when ANY of its records did. Judging it on whichever record happened to come first would let
            // one thin or off-wrist v18 record condemn v18 for the rest of the session — the old form had
            // that same hole, and it is worse now that the verdict names a specific reason.
            var signalByVersion: [Int: Bool] = [:]
            for p in parsed {
                guard let v = p.parsed["hist_version"]?.intValue else { continue }
                let carries = p.parsed["heart_rate"] != nil
                    || p.parsed["gravity_x"] != nil
                    || p.parsed["ppg_waveform"] != nil
                signalByVersion[v] = (signalByVersion[v] ?? false) || carries
            }
            for (v, carriesSignal) in signalByVersion.sorted(by: { $0.key < $1.key }) {
                guard !loggedUnmappedVersions.contains(v) else { continue }
                let support = historicalLayoutSupport(
                    version: v, family: family,
                    hasHeartRate: carriesSignal, hasGravity: false, hasPpgWaveform: false)
                guard support != .supported else { continue }
                loggedUnmappedVersions.insert(v)
                switch support {
                case .unmapped:
                    log?("Historical records use firmware layout v\(v), which NOOP doesn't decode yet: those records carry no heart rate or motion, so any night made only of them can't be staged from the strap. A strap emitting a mix of layouts still stages the nights it can. Please report this (issue #1992).")
                case .decodesWithoutNamedSignal:
                    log?("Historical records use firmware layout v\(v). NOOP decodes it, but these records carry no per-second heart rate and no motion (they hold raw sensor channels nothing scores yet), so any night made only of them can't be staged from the strap. A strap emitting a mix of layouts still stages the nights it can. Please report this (issue #1992).")
                case .decodesIntoItsOwnStream:
                    // No "please report this". The layout decodes, its payload is stored whole, and
                    // nothing is scored from it on purpose, so there is no defect to report and the
                    // #1992 line would be asking for a report about working software.
                    log?("Historical records use firmware layout v\(v): a flash-banked ECG reading. NOOP stores these records whole and reads nothing from them (issue #752) - no rhythm interpretation, no alerts. Nothing is missing and nothing needs reporting.")
                case .supported:
                    break
                }
            }
            let decoded = d.decoded
            // #520: accumulate the motion-magnitude diagnostic across the session; logged once at the
            // session boundary by BLEManager, never per chunk. Merge logic lives in WhoopProtocol so it is
            // covered by swift-packages CI — this app-target file is not.
            sessionDynAccel.merge(decoded.dynAccel)
            // #547: surface a bad-clock strap. extractHistoricalStreams DROPPED any record whose own unix
            // timestamp was implausible (far-past / bogus-2027 / future-dated) before it could pollute the
            // DB. Log it (once it's accrued at least one this session, on the first chunk that sees it) so
            // the user's strap log explains why a clock-broken strap banks fewer rows than expected — this
            // is the strap's clock, not a NOOP decode bug. Observability only; the gate already did the work.
            if decoded.droppedImplausible > 0 {
                let wasZero = sessionDroppedImplausible == 0
                sessionDroppedImplausible += decoded.droppedImplausible
                if wasZero {
                    // #324: append the epoch SPAN of the dropped block + how far off it sits, so the strap log
                    // shows WHETHER the whole banked range is future-dated (safe to fast-forward-discard) or
                    // just a slice. `droppedImplausibleOldestTs/NewestTs` are the records' OWN dated values
                    // (the strap's wrong clock), captured by the #547 gate as it dropped them.
                    let span = BadClockDiagnostics.droppedSpanClause(
                        oldest: decoded.droppedImplausibleOldestTs,
                        newest: decoded.droppedImplausibleNewestTs,
                        now: Int(Date().timeIntervalSince1970))
                    log?("Backfill: dropped record(s) with an implausible timestamp (trim=\(trim))\(span) — the strap's clock is wrong (records dated far in the past or future), so those samples were skipped rather than misfiled onto the wrong day. Fully charge and reconnect the strap so its clock re-syncs.")
                }
            }
            // #324: the strap RTC-state events (RTC_LOST / BOOT / SET_RTC) the #547 gate dropped for a bad
            // own-timestamp — the GROUND TRUTH that the clock reset. Sparse (not per-record), so log each as
            // it appears; the bad `rawTs` is the future/past base the RTC jumped to.
            let nowForRtc = Int(Date().timeIntervalSince1970)
            for ev in decoded.droppedRtcEvents {
                log?("Backfill: strap reported \(ev.kind) with an implausible own-timestamp \(BadClockDiagnostics.isoDay(ev.rawTs)) (\(BadClockDiagnostics.hoursOffset(ev.rawTs, now: nowForRtc)) vs now) — the strap's RTC reset to a wrong base (#324/#928); this is the ground-truth cause of the future-dated banking, not a NOOP decode bug.")
            }
            // #891: packet types this chunk carried that the decoder has no case for. Logged the first
            // time each type appears so a long offload stays readable. This is the only place such a
            // record becomes visible: `default:` drops it and `rejectedHistoricalRecords` archives only
            // type-47, so without this line an offload full of an unmapped type reports a clean sync.
            for (typeName, n) in decoded.unhandledPacketTypes.sorted(by: { $0.key < $1.key }) {
                let firstSighting = sessionUnhandledPacketTypes[typeName] == nil
                sessionUnhandledPacketTypes[typeName, default: 0] += n
                if firstSighting {
                    log?("Backfill: the strap sent \(n) record(s) of packet type \(typeName), which this " +
                         "decoder has no rows for — they are being dropped. If \(typeName) is not a name " +
                         "you recognise, this is a firmware record type NOOP has never mapped: please " +
                         "report it on #891 with the strap model and firmware build.")
                    // #891: and the bytes, so the report is actionable. Without this the line above asks a
                    // reporter to raise an issue about a record that exists nowhere else: `default:` drops
                    // the frame and the reject archive only ever holds type-47. First sighting only, so a
                    // long offload of one unmapped type still costs exactly one dump.
                    //
                    // Taken HERE rather than in the extractor, which is where the Android twin collects it:
                    // `extractHistoricalStreams` receives already-parsed frames, and `ParsedFrame.rawHex` is
                    // deliberately empty on the ingest fast path (`collectFields: false`, D#969), so reading
                    // it there would emit an empty dump on every real offload while passing any test that
                    // builds its own ParsedFrame. The raw bytes only exist at this level. Same log line on
                    // both platforms; no prefix cap, for the reason the reject dump has none.
                    if let line = Backfiller.unmappedTypeDumpLine(typeName: typeName, frames: frames,
                                                                  typeNames: parsed.map(\.typeName)) {
                        log?(line)
                    }
                }
            }
            // Diagnostic (#77): the AGGREGATE silent-loss case — frames arrived but produced no rows at
            // all (CRC fail / unmapped layout / out-of-range timestamp), so this chunk persists nothing
            // yet still acks below and the strap trims past it. The per-version log above only catches
            // unmapped layouts; this catches CRC drops too. Observability only — behaviour unchanged
            // (not acking would wedge the offload on a re-send loop). Surfaces in the user's strap log.
            // Classify FIRST: separate genuinely-undecodable SENSOR records from the strap's own
            // type-50 console/diagnostic frames, which decode to 0 rows by design and are NOT a loss
            // (the "rejected frames" red herring users kept reporting — #77/#120). Drives both the
            // log wording below and the archive guard further down.
            let rejected = d.rejected
            // Tally this chunk's outcome so a completed-but-empty session is distinguishable from a
            // caught-up one (#77 family): did it decode sensor rows, and was it console-only?
            onChunk?(!decoded.isEmpty, decoded.isEmpty && rejected.isEmpty)
            // A chunk that produced no rows AND held no genuine rejects was pure console output — say
            // so calmly so it doesn't read as data loss (the "rejected frames" red herring, #77/#120).
            if decoded.isEmpty && rejected.isEmpty {
                log?("Backfill: \(frames.count) frame(s) this chunk carried no sensor records (strap console/diagnostic output) — normal, nothing to persist (trim=\(trim)).")
            }
            // Log + hex-sample the GENUINE rejects whenever there are any — INCLUDING a partially-decoded
            // chunk (some good rows alongside CRC-failed / unmapped records), which used to archive those
            // raw bytes with no log line at all (only the all-empty case was observable). (ryanbr, PR #123)
            if !rejected.isEmpty {
                log?("Backfill: \(rejected.count) undecodable sensor record(s) of \(frames.count) frame(s) (trim=\(trim)) — archiving raw bytes before ack (CRC/unmapped layout).")
                // #91 / #30: dump a hex sample of the genuine rejects so an unmapped firmware's record
                // layout can be mapped from a user's strap log. Dump the FULL frame (not a 64-byte
                // prefix — v25/v26 records run ~84 B and the truncated tail is exactly where the
                // unmapped motion/HR fields sit), and sample a few more so one log carries enough
                // records to triangulate offsets. These only ever fire for unmapped firmware.
                rejectFramesSeen += rejected.count
                // #1992: spend from a SESSION budget, not a fresh 8 per chunk. See `hexDumpAllowance`.
                let sample = Array(rejected.prefix(Backfiller.hexDumpAllowance(rejected.count, rejectHexBudget)))
                var emptySkipped = 0
                for (i, f) in sample.enumerated() {
                    // #1007: an all-zero frame has no record layout to map, so its hex dump is pure log
                    // bloat (a strap emitting these produced ~4 MB of all-00). Keep the WARNING count above.
                    if isEmptyRecordFrame(f) { emptySkipped += 1; continue }
                    let hex = f.map { String(format: "%02x", $0) }.joined()
                    log?("Backfill: rejected frame[\(i)] \(f.count)B: \(hex)")
                    rejectHexBudget -= 1
                }
                if emptySkipped > 0 {
                    log?("Backfill: #1007 \(emptySkipped)/\(sample.count) sampled frame(s) all-zero (empty payload) - hex dump skipped")
                }
                // Say ONCE that the sample is capped, so a reader knows the dump is a sample rather than
                // everything the strap sent, and where the rest lives.
                if rejectHexBudget <= 0, !rejectHexSuppressedNoted {
                    rejectHexSuppressedNoted = true
                    log?("Backfill: hex dumps capped at \(Backfiller.rejectHexDumpBudget) frame(s) while this connection lasts "
                         + "(\(rejectFramesSeen) reject frame(s) seen so far); the complete records are in the "
                         + "reject archive. Sample is enough to map a layout (#1992)")
                }
            }
            // Commit the decoded rows FIRST (durable). Doing this before the reject archive means a
            // rare insert failure — which returns and re-sends the whole chunk next session — can't
            // leave duplicate lines in the append-only reject archive.
            let counts: (hr: Int, rr: Int, events: Int, battery: Int, spo2: Int, skinTemp: Int, resp: Int, gravity: Int)
            // #1008/#1118: census the batch BEFORE it is stored — the only place the decoder's own
            // emission can be measured, since every existing R-R number is taken after the ON CONFLICT key
            // has already absorbed part of it.
            let rrCensus = RrEmissionStats.compute(decoded.rr.map { (ts: $0.ts, rrMs: $0.rrMs) })
            do {
                counts = try await store.insert(decoded, deviceId: deviceId)
                onBankedOffload(counts)
            } catch {
                // Diag (#601): the decoded rows couldn't be written — this is the "history stalls but live HR
                // works" class. We return WITHOUT acking so the strap keeps this chunk and re-sends it next
                // session (no data loss), but a silent return left a strap log with no trace of the stall.
                log?("Backfill: failed to persist decoded rows (trim=\(trim)): \(error) — holding ack so the strap re-sends this chunk; history won't advance until the write succeeds.")
                persistStalled = true   // #57: stall ALL further acks so an empty END can't advance past this
                return
            }
            // Success-side observability (#150): tally what actually persisted so the session can emit
            // "persisted N rows (M with motion) across K night(s)" — the win-rate signal a log never had.
            let tally = Backfiller.chunkTally(counts: counts, timestamps: decoded.gravity.map(\.ts) + decoded.hr.map(\.ts))
            sessionRowsPersisted += tally.rows
            // #1008/#1118 census accumulation (pre-storage `offered` vs post-key `inserted`).
            sessionRrOffered += rrCensus.intervals
            sessionRrInserted += counts.rr
            sessionRrSumMs += rrCensus.sumRrMs
            if rrCensus.intervals > 0 {
                let lo = decoded.rr.map(\.ts).min() ?? 0
                let hi = decoded.rr.map(\.ts).max() ?? 0
                sessionRrMinTs = min(sessionRrMinTs ?? lo, lo)
                sessionRrMaxTs = max(sessionRrMaxTs ?? hi, hi)
                for i in 0..<4 { sessionRrHist[i] += rrCensus.perSecond[i] }
                for i in 0..<8 { sessionRrGapHist[i] += rrCensus.gapHist[i] }
                for i in 0..<4 { sessionRrFill[i] += rrCensus.fill[i] }
            }
            sessionMotionRows += tally.motion
            sessionSkinTempRows += counts.skinTemp
            sessionNightKeys.formUnion(tally.nights)

            // Connection test mode: per-chunk offload PROGRESS (running session totals), so a report shows
            // the offload advancing rather than only its final outcome. Gated zero-cost.
            emitConnection("offload progress trim=\(trim) chunkRows=\(tally.rows) "
                + "sessionRows=\(sessionRowsPersisted) sessionMotion=\(sessionMotionRows) nights=\(sessionNights)")

            // #77 / #91: any genuinely-undecodable type-47 record in this chunk must be ARCHIVED
            // before we ack — the ack frees the strap's copy, so the archive is the only remaining
            // copy of an unmapped firmware's records. A genuine archive write FAILURE aborts the
            // chunk (no setCursor, no ack) so the strap re-sends it next session — no data loss
            // either way. (A full archive is reported as success by the sink; we still ack.)
            if !rejected.isEmpty, let rejectedSink {
                guard rejectedSink(rejected, trim, family) else {
                    log?("Backfill: rejected-frame archive failed (trim=\(trim)) — holding ack so the strap re-sends.")
                    persistStalled = true   // #57
                    return
                }
            }

            // RAW: only persisted when the research toggle is ON. Default OFF → decoded-only; the
            // chunk is still durably committed (decoded) so the trim is safe to advance + ack.
            if enableRawCapture {
                let meta = RawBatchMeta(
                    batchId: "hist-\(deviceId)-\(trim)",
                    deviceId: deviceId,
                    clockRef: ref,
                    capturedAt: Int(Date().timeIntervalSince1970),
                    startTs: ref.wall,
                    endTs: ref.wall,
                    frameCount: frames.count,
                    byteSize: frames.reduce(0) { $0 + $1.count })
                do { try await store.enqueueRawBatch(meta, frames: frames) } catch {
                    // Diag (#601): raw-capture is ON and the raw batch couldn't be enqueued. Hold the ack
                    // (return) so the strap re-sends — the research toggle's contract is that raw is durable
                    // before the trim advances. Surface it so a stalled offload with raw-capture on is visible.
                    log?("Backfill: failed to enqueue raw batch (trim=\(trim)): \(error) — holding ack so the strap re-sends this chunk; raw capture must be durable before the trim advances.")
                    persistStalled = true   // #57
                    return
                }
            }
        }

        // #150 / #783 / #1: trim=0xFFFFFFFF is the strap's "no valid flash cursor" sentinel. Its MEANING
        // depends on whether this run already banked anything. On the FIRST end of a fresh offload it means
        // "no banked history" (a clock/charge state). But the auto-continuation (#364) re-kicks
        // SEND_HISTORICAL after a run that DID persist rows, and the very next end then carries 0xFFFFFFFF
        // to mean "you are caught up, nothing left past the last trim", NOT "no history". Emitting the scary
        // "fully charge it" line there was wrong and alarmed users whose strap had just synced fine (#783).
        // We gate this AFTER the persist block (#1): a bad-clock/flash strap can emit records on the SAME
        // 0xFFFFFFFF END, so `sessionRowsPersisted` must already include THIS end's own rows before the
        // pick, otherwise a records-bearing no-cursor END false-alarms "no banked history". So gate on
        // `sessionRowsPersisted == 0` HERE: if rows landed (this run or this END), log the neutral caught-up
        // line; a genuinely empty session (0 rows) still gets the real no-history guidance. Logs once per
        // session (loggedNoCursor) and the ack still proceeds below.
        if trim == 0xFFFFFFFF, !loggedNoCursor {
            loggedNoCursor = true
            log?(Backfiller.noCursorLine(rowsPersisted: sessionRowsPersisted, continuedAfterRows: continuedAfterRows))
            // Connection test mode: the no-cursor sentinel as a compact tagged line (gated zero-cost).
            emitConnection(ConnectionTrace.noCursorLine())
        }

        // #57: if an EARLIER chunk this session failed to persist, do NOT advance the cursor or ack — not
        // even for this (possibly empty/metadata) END. An empty END skips the insert and never throws;
        // acking it would trim the strap PAST the held records-carrying chunks, freeing history we never
        // stored. Stall the whole offload until a fresh session with a working store re-offers everything
        // past the last GOOD ack. Twin of the Android guard.
        if persistStalled {
            log?("Backfill: persist stalled earlier this session — NOT acking trim=\(trim) so the strap can't trim past un-stored history. Reconnect once the store is healthy (#57).")
            return
        }

        do { try await store.setCursor("strap_trim", Int(trim)) } catch {
            // Diag (#601): decoded (and raw, if on) are durable but the strap_trim cursor write failed. We
            // return WITHOUT acking — acking now would let the strap trim past records the cursor hasn't
            // recorded, so on reconnect the offload could replay or skip. Holding the ack keeps it safe; the
            // strap re-offers this chunk next session. A silent return here was a prime "history won't advance"
            // suspect with nothing in the log to confirm it.
            log?("Backfill: failed to write strap_trim cursor (trim=\(trim)): \(error) — holding ack so the strap re-sends this chunk; history won't advance until the cursor write succeeds.")
            persistStalled = true   // #57
            return
        }

        ackTrim(trim, endData)
        lastAckedTrim = trim   // #364: record the advanced cursor for the auto-continue spin-detector
    }

    /// Called when a backfill watchdog timer fires (strap went silent mid-offload).
    /// Clears state without acking — the chunk was never durably committed.
    func timeoutFired() {
        isBackfilling = false
        chunk.removeAll(keepingCapacity: true)
        chunkOpen = false
    }
}
