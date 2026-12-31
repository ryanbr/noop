import XCTest
import WhoopStore
@testable import Strand

/// The connected strap's own GATT services decide its family and correct a wrong registry label.
///
/// A WHOOP 4.0 recorded as "WHOOP 5.0 / MG" was never corrected: the DIS attestation can only upgrade
/// 4.0 → 5.0 and the #716 stamp only replaces the "WHOOP" placeholder. The services settle it in either
/// direction, but only for the row this strap owns.
final class BLEManagerConnectedFamilyTests: XCTestCase {

    private let strapId = "6B1C2D3E-0000-4000-8000-00000000ABCD"

    private func whoop(_ model: String, id: String = "my-whoop", peripheralId: String? = nil,
                       brand: String = "WHOOP", status: DeviceStatus = .active,
                       sourceKind: SourceKind = .liveBLE) -> PairedDevice {
        PairedDevice(id: id, brand: brand, model: model, peripheralId: peripheralId,
                     sourceKind: sourceKind, capabilities: [], status: status, addedAt: 0, lastSeenAt: 0)
    }

    private func target(_ rows: [PairedDevice], _ proven: WhoopModel,
                        peripheralId: String? = nil) -> String? {
        BLEManager.registryRowToCorrect(rows, peripheralId: peripheralId ?? strapId, proven: proven)?.id
    }

    // MARK: family from services

    func testOnlyOneVendorServiceProvesAFamily() {
        XCTAssertEqual(BLEManager.familyProvenByServices(exposesWhoop4: true, exposesWhoop5: false), .whoop4)
        XCTAssertEqual(BLEManager.familyProvenByServices(exposesWhoop4: false, exposesWhoop5: true), .whoop5mg)
        XCTAssertNil(BLEManager.familyProvenByServices(exposesWhoop4: true, exposesWhoop5: true))
        XCTAssertNil(BLEManager.familyProvenByServices(exposesWhoop4: false, exposesWhoop5: false))
    }

    // MARK: which row is corrected

    /// THE REGRESSION TEST: a 4.0 labelled 5.0 / MG is relabelled 4.0 once its services prove it.
    func testWhoop4LabelledWhoop5IsCorrected() {
        XCTAssertEqual(target([whoop("WHOOP 5.0 / MG", peripheralId: strapId)], .whoop4), "my-whoop")
    }

    func testWhoop5LabelledWhoop4IsCorrected() {
        XCTAssertEqual(target([whoop("WHOOP 4.0", peripheralId: strapId)], .whoop5mg), "my-whoop")
    }

    /// The legacy "WHOOP" placeholder resolves to 5.0 / MG, so on a 4.0 it is wrong and is corrected…
    func testPlaceholderOnWhoop4IsCorrected() {
        XCTAssertEqual(target([whoop("WHOOP", peripheralId: strapId)], .whoop4), "my-whoop")
    }

    /// …and on a 5.0 / MG it already resolves to the right family, so it is left alone.
    func testPlaceholderOnWhoop5IsLeftAlone() {
        XCTAssertNil(target([whoop("WHOOP", peripheralId: strapId)], .whoop5mg))
    }

    func testCorrectLabelIsLeftAlone() {
        XCTAssertNil(target([whoop("WHOOP 4.0", peripheralId: strapId)], .whoop4))
        XCTAssertNil(target([whoop("WHOOP 5.0 / MG", peripheralId: strapId)], .whoop5mg))
    }

    /// The Add-Device wizard's bare spellings are the same hardware, so they are not rewritten.
    func testWizardSpellingsOfTheRightFamilyAreLeftAlone() {
        XCTAssertNil(target([whoop("4.0", peripheralId: strapId)], .whoop4))
        XCTAssertNil(target([whoop("5.0 MG", peripheralId: strapId)], .whoop5mg))
        XCTAssertEqual(target([whoop("5.0 MG", peripheralId: strapId)], .whoop4), "my-whoop")
    }

    func testPeripheralIdMatchIsCaseInsensitive() {
        XCTAssertEqual(target([whoop("WHOOP 5.0 / MG", peripheralId: strapId.lowercased())], .whoop4),
                       "my-whoop")
    }

    /// Two straps paired, the 5/MG active: connecting the 4.0 relabels the 4.0's row, never the active one.
    func testOnlyTheConnectedStrapsRowIsCorrected() {
        let rows = [
            whoop("WHOOP 5.0 / MG", id: "whoop-mg", peripheralId: "OTHER-STRAP"),
            whoop("WHOOP 5.0 / MG", id: "whoop-4", peripheralId: strapId, status: .paired),
        ]
        XCTAssertEqual(target(rows, .whoop4), "whoop-4")
    }

    func testAnotherStrapsRowIsNeverCorrected() {
        XCTAssertNil(target([whoop("WHOOP 5.0 / MG", peripheralId: "OTHER-STRAP")], .whoop4))
    }

    func testSoleUnadoptedRowIsCorrected() {
        XCTAssertEqual(target([whoop("WHOOP 5.0 / MG")], .whoop4), "my-whoop")
    }

    func testUnadoptedRowAmongSeveralIsNotGuessed() {
        let rows = [whoop("WHOOP 5.0 / MG"), whoop("H10", id: "polar", brand: "Polar", status: .paired)]
        XCTAssertNil(target(rows, .whoop4))
    }

    func testDuplicateRowsForOneStrapAreNotGuessed() {
        let rows = [whoop("WHOOP 5.0 / MG", id: "a", peripheralId: strapId),
                    whoop("WHOOP 5.0 / MG", id: "b", peripheralId: strapId, status: .paired)]
        XCTAssertNil(target(rows, .whoop4))
    }

    func testArchivedRowsAreIgnored() {
        let rows = [whoop("WHOOP 5.0 / MG", id: "old", peripheralId: strapId, status: .archived),
                    whoop("WHOOP 5.0 / MG", id: "new", peripheralId: strapId)]
        XCTAssertEqual(target(rows, .whoop4), "new")
        XCTAssertNil(target([whoop("WHOOP 5.0 / MG", peripheralId: strapId, status: .archived)], .whoop4))
    }

    func testNonWhoopAndImportRowsAreNeverRelabelled() {
        XCTAssertNil(target([whoop("H10", peripheralId: strapId, brand: "Polar")], .whoop4))
        XCTAssertNil(target([whoop("WHOOP 5.0 / MG", sourceKind: .fileImport)], .whoop4))
    }

    func testEmptyPeripheralIdCorrectsNothing() {
        XCTAssertNil(target([whoop("WHOOP 5.0 / MG")], .whoop4, peripheralId: ""))
    }
}
