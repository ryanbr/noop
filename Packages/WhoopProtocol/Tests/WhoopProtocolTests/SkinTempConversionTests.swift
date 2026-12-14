import XCTest
@testable import WhoopProtocol

/// Device-family-aware skin-temp raw→°C conversion (#938, #2945).
///
/// The historical `skin_temp_raw` register is on DIFFERENT scales per family: CENTIDEGREES on the 5/MG
/// v18 (@73) and DECIDEGREES on the WHOOP 4.0 v24 (@76, #2945). These tests pin both scales and the 4.0
/// per-device plausibility gate so a regression that unifies them fails loudly.
final class SkinTempConversionTests: XCTestCase {

    // MARK: - WHOOP 5/MG (unchanged: raw/100 centidegrees)

    /// The proven 5/MG scale: the real Whoop5HistoricalTests captures read worn 3057 = 30.6 °C and
    /// off-wrist 2247 = 22.5 °C — physically right on both ends. This must NOT change.
    func testWhoop5IsUnchangedCentidegrees() {
        XCTAssertEqual(skinTempCelsius(raw: 3057, family: .whoop5), 30.57, accuracy: 1e-9)
        XCTAssertEqual(skinTempCelsius(raw: 2247, family: .whoop5), 22.47, accuracy: 1e-9)
        XCTAssertEqual(skinTempCelsius(raw: 3400, family: .whoop5), 34.0, accuracy: 1e-9)
    }

    // MARK: - WHOOP 4.0 v24 @76 (raw/10, #2945)

    func testWhoop4IsDecidegrees() {
        XCTAssertEqual(skinTempCelsius(raw: 327, family: .whoop4), 32.7, accuracy: 1e-9)
        XCTAssertEqual(skinTempCelsius(raw: 330, family: .whoop4), 33.0, accuracy: 1e-9)
    }

    /// The 4.0 scale is DIFFERENT from the 5/MG scale for the same register value — a regression that reuses
    /// /100 for a 4.0 would collapse these to equal and fail here.
    func testWhoop4AndWhoop5DifferForTheSameRaw() {
        XCTAssertNotEqual(skinTempCelsius(raw: 826, family: .whoop4),
                          skinTempCelsius(raw: 826, family: .whoop5), accuracy: 1e-6)
    }

    // MARK: - devicePlausible (#2945)

    func testDevicePlausibleAllWornRaws() {
        XCTAssertTrue(Whoop4SkinTemp.devicePlausible(Array(repeating: 327, count: 100)))
    }

    /// 95% at 684 (68.4 °C, outside 20...45) → more than 90% outside → implausible.
    func testDevicePlausibleFalseWhenMostOutside() {
        let raws = Array(repeating: 684, count: 95) + Array(repeating: 327, count: 5)
        XCTAssertFalse(Whoop4SkinTemp.devicePlausible(raws))
    }

    /// Exactly 90% outside is NOT more than 90% → still plausible.
    func testDevicePlausibleTrueAtExactlyNinetyPercentOutside() {
        let raws = Array(repeating: 684, count: 90) + Array(repeating: 327, count: 10)
        XCTAssertTrue(Whoop4SkinTemp.devicePlausible(raws))
    }

    func testDevicePlausibleEmptyIsTrue() {
        XCTAssertTrue(Whoop4SkinTemp.devicePlausible([]))
    }

    func testEnabledKey() {
        XCTAssertEqual(Whoop4SkinTemp.enabledKey, "enableWhoop4SkinTemp76")
    }
}
