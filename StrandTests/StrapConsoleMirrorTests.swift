import XCTest
@testable import Strand

/// Guards that the strap's own console narration actually REACHES the log.
///
/// The bug this exists for was not a decode bug and not a key bug — both of those were right. Offload
/// frames are routed straight to the Backfiller and never reach `FrameRouter.handle`, and `CONSOLE_LOGS`
/// is an offload type, so the handler that mirrors the text only ever saw the rare console frame arriving
/// outside a sync. Every line worth having — `PullStats`, `History burst success`, `Historical Dump
/// Complete` — is emitted DURING a sync, and was routed past the code meant to surface it.
///
/// Nothing caught that, because nothing asserted the call site existed. Unit tests passed and app-build
/// was green on a feature that could not fire. So this test reads the source: the two offload branches
/// (WHOOP4 and 5/MG are separate paths) must each invoke the carve-out.
@MainActor
final class StrapConsoleMirrorTests: XCTestCase {

    private func bleManagerSource() throws -> String {
        // StrandTests/<this file> → repo root → Strand/BLE/BLEManager.swift
        let here = URL(fileURLWithPath: #filePath)
        let root = here.deletingLastPathComponent().deletingLastPathComponent()
        let url = root.appendingPathComponent("Strand/BLE/BLEManager.swift")
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// Both offload branches must mirror the console, or one family goes silent mid-sync — which is the
    /// exact shape of the original defect, just per-family instead of everywhere.
    func testBothOffloadBranchesMirrorTheStrapConsole() throws {
        let src = try bleManagerSource()
        let calls = src.components(separatedBy: "router.mirrorStrapConsoleIfPresent(frame: frame)").count - 1
        XCTAssertEqual(calls, 2,
                       "expected the console carve-out in BOTH offload branches (WHOOP4 + 5/MG); "
                       + "found \(calls). Without it the strap's narration is dropped for that family "
                       + "during exactly the sync it describes.")
    }

    /// The carve-out has to sit INSIDE the offload branch, beside the gesture one. If it drifted out to
    /// the live path it would compile, pass the count check above, and still never fire during a sync.
    func testTheCarveOutSitsBesideTheLiveGestureOne() throws {
        let src = try bleManagerSource()
        for part in src.components(separatedBy: "router.mirrorStrapConsoleIfPresent(frame: frame)").dropLast() {
            let tail = String(part.suffix(400))
            XCTAssertTrue(tail.contains("dispatchLiveGestureIfFresh"),
                          "each console carve-out must sit with the live-gesture carve-out inside the "
                          + "offload branch; one appears to have drifted to the live path, where it is "
                          + "redundant with `handle` and silent during a sync")
        }
    }

    // MARK: - Per-drain suppression (#1538)

    /// Outside a drain every line mirrors; during one, only with the Connection mode on.
    func testPredicateFourCombinations() {
        XCTAssertTrue(FrameRouter.shouldMirrorStrapConsole(backfilling: false, connectionModeOn: false))
        XCTAssertTrue(FrameRouter.shouldMirrorStrapConsole(backfilling: false, connectionModeOn: true))
        XCTAssertFalse(FrameRouter.shouldMirrorStrapConsole(backfilling: true, connectionModeOn: false))
        XCTAssertTrue(FrameRouter.shouldMirrorStrapConsole(backfilling: true, connectionModeOn: true))
    }

    private func summaryLines(_ live: LiveState) -> [String] {
        live.log.filter { $0.contains("lines not mirrored during this drain") }
    }

    /// Three withheld lines produce exactly one summary, carrying the count, and nothing else reaches the log.
    func testSuppressedLinesAreSummarisedOnce() {
        let live = LiveState()
        let router = FrameRouter(state: live)
        for i in 0..<3 {
            router.mirrorStrapConsole(text: "History burst success. Trim: \(i)",
                                      backfilling: true, connectionModeOn: false)
        }
        XCTAssertTrue(live.log.filter { $0.contains("strap:") }.isEmpty, "withheld lines must not be logged")
        XCTAssertTrue(summaryLines(live).isEmpty, "the summary is written at drain end, not per line")

        router.flushStrapConsoleSuppressionSummary()
        XCTAssertEqual(summaryLines(live).count, 1)
        XCTAssertTrue(summaryLines(live)[0].contains("strap console: 3 lines not mirrored during this drain "
                                                     + "(Connection mode off)"), "\(summaryLines(live))")

        router.flushStrapConsoleSuppressionSummary()
        XCTAssertEqual(summaryLines(live).count, 1, "the counter resets; a second flush says nothing")
    }

    /// Lines that were mirrored leave nothing to summarise.
    func testNoSummaryWhenNothingWasSuppressed() {
        let live = LiveState()
        let router = FrameRouter(state: live)
        router.mirrorStrapConsole(text: "PullStats: Data: 4", backfilling: false, connectionModeOn: false)
        router.mirrorStrapConsole(text: "PullStats: Data: 5", backfilling: true, connectionModeOn: true)
        router.flushStrapConsoleSuppressionSummary()
        XCTAssertTrue(summaryLines(live).isEmpty)
        XCTAssertEqual(live.log.filter { $0.contains("strap:") }.count, 2)
    }

    /// The WHOOP 4 ack line shares the puffin throttle rather than logging every chunk.
    func testWhoop4AckLineIsThrottledLikePuffin() throws {
        let src = try bleManagerSource()
        XCTAssertTrue(src.contains("ack #\\(historicalAckLogCounter) payload=\\(hex(payload))"),
                      "the WHOOP 4 history ack must log as `ack #N` on the shared counter")
    }
}
