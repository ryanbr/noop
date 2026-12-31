package com.noop.ble

import com.noop.data.PairedDeviceRow
import com.noop.protocol.DeviceFamily

/**
 * The connected strap's own GATT services decide its family and correct a wrong registry label.
 * Twin of Swift `BLEManager.familyProvenByServices` / `BLEManager.registryRowToCorrect`.
 *
 * A WHOOP 4.0 recorded as "WHOOP 5.0 / MG" was never corrected: the DIS attestation can only upgrade
 * 4.0 -> 5.0 and the #716 stamp only replaces the "WHOOP" placeholder. The services settle it in either
 * direction, but only for the row this strap owns.
 */
internal object ConnectedFamilyCorrection {

    /** The family the discovered services prove, or null when they prove nothing (neither vendor service,
     *  or both). Only an unambiguous answer may relabel a device. */
    fun provenByServices(exposesWhoop4: Boolean, exposesWhoop5: Boolean): DeviceFamily? = when {
        exposesWhoop4 == exposesWhoop5 -> null
        exposesWhoop4 -> DeviceFamily.WHOOP4
        else -> DeviceFamily.WHOOP5
    }

    /** The registry label written for a proven family: the full picker spellings. */
    fun modelLabel(family: DeviceFamily): String =
        if (family == DeviceFamily.WHOOP4) "WHOOP 4.0" else "WHOOP 5.0 / MG"

    /**
     * The registry row whose model should be rewritten to [proven], or null to leave the registry alone.
     * Targeting follows `reconcileModelFromAttestation`: the row carrying this strap's address, else the
     * sole non-archived row when it has never been adopted. Never "whichever row is active" - with two
     * straps paired that would relabel the other one. Families are compared, not strings, because the
     * registry holds several spellings of each model ("4.0", "WHOOP 4.0", "5.0 MG", ...).
     */
    fun rowToCorrect(rows: List<PairedDeviceRow>, address: String?, proven: DeviceFamily): PairedDeviceRow? {
        if (address.isNullOrEmpty()) return null
        val live = rows.filter { it.status != "archived" }
        val byAddress = live.filter { it.peripheralId?.equals(address, ignoreCase = true) == true }
        val target = when {
            byAddress.size == 1 -> byAddress[0]
            // Two rows claiming one strap is a registry problem this path must not guess its way through.
            byAddress.size > 1 -> null
            else -> live.singleOrNull()?.takeIf { it.peripheralId == null }
        } ?: return null
        if (target.sourceKind != "liveBLE") return null
        val recorded = DeviceFamily.forRegistryDevice(target.model, target.brand) ?: return null
        return target.takeIf { recorded != proven }
    }
}
