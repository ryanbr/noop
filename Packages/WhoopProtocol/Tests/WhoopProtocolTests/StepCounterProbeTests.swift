import XCTest
@testable import WhoopProtocol

/// #2945: v24 frame-92 cumulative counter. Instrumentation only; these pin the decode and validity gate.
final class StepCounterProbeTests: XCTestCase {
    func testRawDecodeIsU32LittleEndianAt92() {
        var f = [UInt8](repeating: 0, count: 96); f[92] = 0x51; f[93] = 0x0C   // 3153
        XCTAssertEqual(StepCounterProbe.raw(f), 3153)
        XCTAssertNil(StepCounterProbe.raw([UInt8](repeating: 0, count: 95)))
    }

    func testDeltaRejectsResetAndImplausibleRate() {
        XCTAssertEqual(StepCounterProbe.delta(previous: 3153, current: 6248, seconds: 499 * 60), 3095)
        XCTAssertNil(StepCounterProbe.delta(previous: 100, current: 50, seconds: 60))     // went backwards
        XCTAssertNil(StepCounterProbe.delta(previous: 0, current: 251, seconds: 60))      // > 250 per minute
        XCTAssertNil(StepCounterProbe.delta(previous: 0, current: 1, seconds: 0))
    }

    func testPerUserScale() {
        XCTAssertEqual(StepCounterProbe.delta(previous: 0, current: 755, seconds: 600, scale: 624.0 / 755)!, 624, accuracy: 1e-9)
    }
}
