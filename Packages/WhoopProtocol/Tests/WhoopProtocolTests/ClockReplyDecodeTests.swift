import XCTest
@testable import WhoopProtocol

/// #2869: a SYNTHETIC frame in the shape of a real 4.0 GET_CLOCK reply must
/// decode to the strap clock the correlation reads. Pins the decoder side of the clock seam.
final class ClockReplyDecodeTests: XCTestCase {
    private func bytes(_ h: String) -> [UInt8] {
        stride(from: 0, to: h.count, by: 2).map { i in
            let s = h.index(h.startIndex, offsetBy: i)
            return UInt8(h[s..<h.index(s, offsetBy: 2)], radix: 16)!
        }
    }

    func testRealGetClockReplyDecodesClock() {
        let f = bytes("aa14000324100b020100f1536500000000000000e2154cf3")
        XCTAssertTrue(verifyFrame(f, family: .whoop4).ok)
        let p = parseFrame(f, family: .whoop4)
        XCTAssertTrue(p.ok)
        XCTAssertEqual(p.cmdName, "GET_CLOCK(11)")
        XCTAssertEqual(p.parsed["clock"]?.intValue, 1_700_000_000)
        XCTAssertEqual(p.parsed["resp_seq"]?.intValue, 2)
    }
}
