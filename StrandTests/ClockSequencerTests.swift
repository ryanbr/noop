import XCTest
@testable import Strand

/// #2869: the WHOOP 4.0 clock exchange ordering. Hardware: GET_CLOCK straight behind SET_CLOCK was never
/// answered; GET after the SET reply (or ~1 s) always was.
final class ClockSequencerTests: XCTestCase {
    func testGetNeverBeforeSetAckOrOneSecond() {
        var q = ClockSequencer()
        XCTAssertEqual(q.start(legacyOnly: false, getPayload: [0x00], now: 100), [.sendSet(legacyOnly: false)])
        XCTAssertEqual(q.tick(now: 100.0), [])
        XCTAssertEqual(q.tick(now: 100.99), [], "no GET before 1 s without an ack")
        XCTAssertEqual(q.tick(now: 101.0), [.sendGet(payload: [0x00])])
        XCTAssertEqual(q.tick(now: 105), [], "exactly one GET")
        XCTAssertEqual(q.setAcked(now: 105), [], "late ack after the timeout sends nothing more")
    }

    func testAckReleasesGetImmediatelyAndOnce() {
        var q = ClockSequencer()
        _ = q.start(legacyOnly: false, getPayload: [], now: 0)
        XCTAssertEqual(q.setAcked(now: 0.2), [.sendGet(payload: [])])
        XCTAssertEqual(q.setAcked(now: 0.3), [], "second SET ack (two forms) does not send a second GET")
        XCTAssertEqual(q.tick(now: 5), [])
    }

    func testLegacyOnlyFallsBackToBothFormsOnceThenGets() {
        var q = ClockSequencer()
        XCTAssertEqual(q.start(legacyOnly: true, getPayload: [0x00], now: 0), [.sendSet(legacyOnly: true)])
        XCTAssertEqual(q.tick(now: 1), [.sendSet(legacyOnly: false)], "no 9-byte ack in 1 s: both forms once")
        XCTAssertEqual(q.tick(now: 1.5), [], "fresh 1 s wait after the fallback SET")
        XCTAssertEqual(q.tick(now: 2), [.sendGet(payload: [0x00])], "no second fallback")
    }

    func testSetOnlyExchangeSendsNoGet() {
        var q = ClockSequencer()
        _ = q.start(legacyOnly: false, getPayload: nil, now: 0)
        XCTAssertEqual(q.setAcked(now: 0.1), [])
    }

    /// #2869 hardware: an offload started on top of an unanswered GET_CLOCK and the reply was lost. The
    /// connect sync must wait until the exchange is over: SET pending, or within 3 s of an unanswered GET.
    func testSyncWaitsForClockExchange() {
        var q = ClockSequencer()
        XCTAssertFalse(q.busy(now: 0), "idle before any exchange")
        _ = q.start(legacyOnly: false, getPayload: [0x00], now: 10)
        XCTAssertTrue(q.busy(now: 10.5), "SET reply pending")
        XCTAssertEqual(q.setAcked(now: 10.6), [.sendGet(payload: [0x00])])
        XCTAssertTrue(q.busy(now: 11), "GET unanswered, inside 3 s")
        XCTAssertTrue(q.busy(now: 13.59))
        XCTAssertFalse(q.busy(now: 13.6), "3 s after the GET: sync may start")
        _ = q.start(legacyOnly: false, getPayload: [0x00], now: 20)
        _ = q.setAcked(now: 20.1)
        q.getReplied()
        XCTAssertFalse(q.busy(now: 20.2), "GET answered: sync may start at once")
    }

    func testRetryOnlyWhenIdleAndThreeSecondsSinceGet() {
        var q = ClockSequencer()
        _ = q.start(legacyOnly: true, getPayload: [0x00], now: 0)
        XCTAssertFalse(q.mayRetry(now: 0.5), "never on top of a pending SET")
        _ = q.setAcked(now: 0.6)
        XCTAssertFalse(q.mayRetry(now: 0.6), "never in the same second as the GET (the 11:35 race)")
        XCTAssertFalse(q.mayRetry(now: 3.59))
        XCTAssertTrue(q.mayRetry(now: 3.6))
    }

    func testMemoryKeyedToFirmware() {
        XCTAssertTrue(ClockFormMemory.legacyOnly(storedFirmware: "41.13.2.0", currentFirmware: "41.13.2.0"))
        XCTAssertFalse(ClockFormMemory.legacyOnly(storedFirmware: "41.13.2.0", currentFirmware: "41.16.3.0"))
        XCTAssertFalse(ClockFormMemory.legacyOnly(storedFirmware: "41.13.2.0", currentFirmware: nil), "unknown fw: send both")
        XCTAssertFalse(ClockFormMemory.legacyOnly(storedFirmware: nil, currentFirmware: "41.13.2.0"))
        XCTAssertTrue(ClockFormMemory.shouldClear(storedFirmware: "41.13.2.0", currentFirmware: "41.16.3.0"), "fw change clears")
        XCTAssertFalse(ClockFormMemory.shouldClear(storedFirmware: "41.13.2.0", currentFirmware: nil), "unknown fw keeps")
        XCTAssertTrue(ClockFormMemory.shouldRecord(legacyAcked: true, shortFormAcked: false))
        XCTAssertFalse(ClockFormMemory.shouldRecord(legacyAcked: true, shortFormAcked: true), "newer fw acks both: no memory")
    }
}
