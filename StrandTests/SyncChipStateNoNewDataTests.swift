import XCTest
@testable import Strand

/// Board UI fix 2: a completed offload that persisted 0 rows is a check, never a green "Synced".
final class SyncChipStateNoNewDataTests: XCTestCase {
    private let now = 10_000.0
    private func r(backfilling: Bool = false, _ last: Double?, _ empty: Bool, _ data: Double?) -> SyncChipState {
        SyncChipState.resolve(backfilling: backfilling, chunks: 3, pagesBehindAtConnect: 0, lastSyncedAt: last,
                              lastSyncEmpty: empty, lastDataSyncedAt: data, historySyncExperimental: false, now: now)
    }

    func testEmptyOffloadNeverReadsSynced() {
        for data in [nil, now - 600, now - 30] as [Double?] {
            if case .synced = r(now - 480, true, data) { XCTFail("empty offload read as synced") }
        }
        XCTAssertEqual(r(now - 480, true, now - 7200), .noNewData(checkedAgoText: "8m"))
    }

    func testSyncedUsesLastDataOffload() {
        XCTAssertEqual(r(now - 60, false, now - 60), .synced(agoText: "1m"))
        XCTAssertEqual(r(now - 60, false, nil), .synced(agoText: "1m"))   // relaunch seed: no data stamp yet
    }

    func testSyncingAndHidden() {
        XCTAssertEqual(r(backfilling: true, now - 60, true, nil), .syncing(chunks: 3, pagesBehind: nil))
        XCTAssertEqual(r(nil, false, nil), .hidden)
    }

    /// An interrupted offload never reaches HISTORY_COMPLETE (the only writer of lastSyncEmpty), so its
    /// inputs are unchanged and the readout after backfilling drops is the pre-offload one.
    func testInterruptedOffloadLeavesReadoutUnchanged() {
        XCTAssertEqual(r(now - 480, true, now - 7200), .noNewData(checkedAgoText: "8m"))
    }
}
