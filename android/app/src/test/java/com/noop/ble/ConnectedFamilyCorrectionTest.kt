package com.noop.ble

import com.noop.data.PairedDeviceRow
import com.noop.protocol.DeviceFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Twin of the macOS `BLEManagerConnectedFamilyTests`. */
class ConnectedFamilyCorrectionTest {

    private val strap = "C9:11:22:33:44:BE"

    private fun whoop(
        model: String, id: String = "my-whoop", peripheralId: String? = null, brand: String = "WHOOP",
        status: String = "active", sourceKind: String = "liveBLE",
    ) = PairedDeviceRow(id = id, brand = brand, model = model, nickname = null, peripheralId = peripheralId,
        sourceKind = sourceKind, capabilities = "", status = status, addedAt = 0, lastSeenAt = 0)

    private fun target(rows: List<PairedDeviceRow>, proven: DeviceFamily, address: String? = strap) =
        ConnectedFamilyCorrection.rowToCorrect(rows, address, proven)?.id

    @Test fun onlyOneVendorServiceProvesAFamily() {
        assertEquals(DeviceFamily.WHOOP4, ConnectedFamilyCorrection.provenByServices(true, false))
        assertEquals(DeviceFamily.WHOOP5, ConnectedFamilyCorrection.provenByServices(false, true))
        assertNull(ConnectedFamilyCorrection.provenByServices(true, true))
        assertNull(ConnectedFamilyCorrection.provenByServices(false, false))
    }

    /** THE REGRESSION TEST: a 4.0 labelled 5.0 / MG is relabelled 4.0 once its services prove it. */
    @Test fun whoop4LabelledWhoop5IsCorrected() =
        assertEquals("my-whoop", target(listOf(whoop("WHOOP 5.0 / MG", peripheralId = strap)), DeviceFamily.WHOOP4))

    @Test fun whoop5LabelledWhoop4IsCorrected() =
        assertEquals("my-whoop", target(listOf(whoop("WHOOP 4.0", peripheralId = strap)), DeviceFamily.WHOOP5))

    @Test fun placeholderIsCorrectedOnlyOnWhoop4() {
        assertEquals("my-whoop", target(listOf(whoop("WHOOP", peripheralId = strap)), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("WHOOP", peripheralId = strap)), DeviceFamily.WHOOP5))
    }

    @Test fun rightFamilyInAnySpellingIsLeftAlone() {
        assertNull(target(listOf(whoop("WHOOP 4.0", peripheralId = strap)), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("4.0", peripheralId = strap)), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("5.0 MG", peripheralId = strap)), DeviceFamily.WHOOP5))
        assertEquals("my-whoop", target(listOf(whoop("5.0 MG", peripheralId = strap)), DeviceFamily.WHOOP4))
    }

    @Test fun addressMatchIsCaseInsensitive() =
        assertEquals("my-whoop",
            target(listOf(whoop("WHOOP 5.0 / MG", peripheralId = strap.lowercase())), DeviceFamily.WHOOP4))

    @Test fun onlyTheConnectedStrapsRowIsCorrected() {
        val rows = listOf(whoop("WHOOP 5.0 / MG", id = "whoop-mg", peripheralId = "AA:AA:AA:AA:AA:AA"),
            whoop("WHOOP 5.0 / MG", id = "whoop-4", peripheralId = strap, status = "paired"))
        assertEquals("whoop-4", target(rows, DeviceFamily.WHOOP4))
        assertNull(target(rows.take(1), DeviceFamily.WHOOP4))
    }

    @Test fun soleUnadoptedRowIsCorrectedButNotGuessedAmongSeveral() {
        assertEquals("my-whoop", target(listOf(whoop("WHOOP 5.0 / MG")), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("WHOOP 5.0 / MG"), whoop("H10", id = "polar", brand = "Polar", status = "paired")),
            DeviceFamily.WHOOP4))
    }

    @Test fun duplicateAndArchivedRows() {
        assertNull(target(listOf(whoop("WHOOP 5.0 / MG", id = "a", peripheralId = strap),
            whoop("WHOOP 5.0 / MG", id = "b", peripheralId = strap, status = "paired")), DeviceFamily.WHOOP4))
        assertEquals("new", target(listOf(whoop("WHOOP 5.0 / MG", id = "old", peripheralId = strap, status = "archived"),
            whoop("WHOOP 5.0 / MG", id = "new", peripheralId = strap)), DeviceFamily.WHOOP4))
    }

    @Test fun nonWhoopImportAndMissingAddressCorrectNothing() {
        assertNull(target(listOf(whoop("H10", peripheralId = strap, brand = "Polar")), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("WHOOP 5.0 / MG", sourceKind = "fileImport")), DeviceFamily.WHOOP4))
        assertNull(target(listOf(whoop("WHOOP 5.0 / MG")), DeviceFamily.WHOOP4, address = null))
        assertNull(target(listOf(whoop("WHOOP 5.0 / MG")), DeviceFamily.WHOOP4, address = ""))
    }
}
