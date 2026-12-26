import XCTest
@testable import StrandDesign

/// `NoopButtonRow` keeps equal columns only while the WIDEST label fits its share of the row.
final class NoopButtonRowTests: XCTestCase {
    private func fits(_ widths: [CGFloat], in width: CGFloat?) -> Bool {
        NoopButtonRow.fitsInColumns(idealWidths: widths, spacing: 12, width: width)
    }

    func testPairThatFitsItsHalvesStaysInColumns() {
        XCTAssertTrue(fits([150, 160], in: 360))
    }

    /// The case an `HStack` or `ViewThatFits` gets wrong: the sum fits, but one half does not.
    func testUnevenPairStacksEvenWhenTheSumFits() {
        XCTAssertLessThanOrEqual(110 + 220 + 12, 360)
        XCTAssertFalse(fits([110, 220], in: 360))
    }

    func testExactFitAndSubPixelRoundingStayInColumns() {
        XCTAssertTrue(fits([174, 174], in: 360))
        XCTAssertTrue(fits([174.2, 100], in: 360))
        XCTAssertFalse(fits([175, 100], in: 360))
    }

    func testSpacingCountsBetweenEveryChild() {
        XCTAssertTrue(fits([100, 100, 100], in: 324))
        XCTAssertFalse(fits([100, 100, 100], in: 320))
    }

    func testIdealSizeQueryAndTrivialRowsUseColumns() {
        XCTAssertTrue(fits([500, 500], in: nil))
        XCTAssertTrue(fits([], in: 100))
        XCTAssertTrue(fits([80], in: 100))
        XCTAssertFalse(fits([120], in: 100))
    }
}
