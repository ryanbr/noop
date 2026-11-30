package com.noop.ui

import com.noop.R
import androidx.compose.ui.res.stringResource
import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.noop.analytics.LabBookProjection
import com.noop.analytics.LabMarkerCategory
import com.noop.analytics.MarkerCatalog
import com.noop.analytics.MarkerDefinition
import com.noop.data.LabMarkerRow
import com.noop.ingest.LabMarkerCsvImport
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

// MARK: - Marker editor (manual entry — MVP) — Compose twin of MarkerEditorView.swift
//
// The "+ add a reading" sheet for the Lab Book (Health Records pillar, spec §"Add / edit a
// marker"). Pick a marker from MarkerCatalog (searchable) OR add a custom marker, then:
// value (numeric, the canonical unit prefilled, a unit switcher where sensible — mmol/L↔
// mg/dL, conversion shown), date taken, optional note, and an OPTIONAL "reference range
// from my report" — NEVER a NOOP-shipped range. Blood pressure is a PAIRED marker
// (systolic + diastolic entered together, stored as two keys).
//
// On save it hands the caller `List<LabMarkerRow>` (one row, or two for BP) under the
// strap device id; the caller persists (which also projects to metricSeries) + reloads.
// SELF-CONTAINED: no AppViewModel/Settings edits; the sheet owns all its state.
//
// NON-CLINICAL: captures only what the user types. The reference field is theirs, shown
// back verbatim — NOOP defines no ranges and asserts no normality.

private const val EDITOR_STRAP_DEVICE_ID = "my-whoop"

@Composable
fun MarkerEditorScreen(
    onDismiss: () -> Unit,
    onSave: (List<LabMarkerRow>) -> Unit,
) {
    var selection by remember { mutableStateOf<MarkerDefinition?>(null) }
    var addingCustom by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var customUnit by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    var valueText by remember { mutableStateOf("") }
    var diastolicText by remember { mutableStateOf("") }
    var unitChoice by remember { mutableStateOf(0) }
    var takenAtMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var note by remember { mutableStateOf("") }
    var referenceText by remember { mutableStateOf("") }

    val markerKey = remember(selection, customName, addingCustom) {
        if (addingCustom) MarkerUnits.slug(customName) else (selection?.key ?: "")
    }
    val isBloodPressure = markerKey == LabBookProjection.BP_SYSTOLIC_KEY
    val canonicalUnit = remember(markerKey, customUnit, addingCustom) {
        if (addingCustom) customUnit else MarkerCatalog.definition(markerKey)?.canonicalUnit ?: ""
    }
    val unitOptions = remember(markerKey, canonicalUnit, addingCustom) {
        if (addingCustom) listOf(customUnit) else MarkerUnits.options(markerKey, canonicalUnit)
    }
    val activeUnit = unitOptions.getOrElse(unitChoice) { canonicalUnit }

    fun parsed(s: String): Double? = s.trim().toDoubleOrNull()

    // Build the validated draft row(s): two for BP, one otherwise. Empty when not usable yet.
    val drafts: List<LabMarkerRow> = run {
        val epoch = takenAtMillis / 1000L
        val day = labDayKey(takenAtMillis)
        val trimmedNote = note.trim().ifEmpty { null }
        val trimmedRef = referenceText.trim().ifEmpty { null }
        fun row(key: String, category: LabMarkerCategory, value: Double, unit: String) = LabMarkerRow(
            id = "$key-$epoch-${UUID.randomUUID().toString().take(8)}",
            deviceId = EDITOR_STRAP_DEVICE_ID,
            markerKey = key,
            category = category.raw,
            day = day,
            takenAt = epoch,
            value = value,
            valueText = null,
            unit = unit,
            source = "manual",
            note = trimmedNote,
            referenceText = trimmedRef,
        )
        when {
            addingCustom -> {
                val v = parsed(valueText)
                if (customName.isBlank() || customUnit.isBlank() || v == null) emptyList()
                else listOf(row(markerKey, LabMarkerCategory.OTHER, v, customUnit))
            }
            selection == null -> emptyList()
            isBloodPressure -> {
                val sys = parsed(valueText)
                val dia = parsed(diastolicText)
                if (sys == null || dia == null) emptyList()
                else listOf(
                    row(LabBookProjection.BP_SYSTOLIC_KEY, LabMarkerCategory.BLOOD_PRESSURE, sys, "mmHg"),
                    row(LabBookProjection.BP_DIASTOLIC_KEY, LabMarkerCategory.BLOOD_PRESSURE, dia, "mmHg"),
                )
            }
            else -> {
                val raw = parsed(valueText)
                if (raw == null) emptyList()
                else {
                    val stored = MarkerUnits.toCanonical(markerKey, raw, activeUnit)
                    listOf(row(markerKey, selection!!.category, stored, canonicalUnit))
                }
            }
        }
    }

    NoopBottomSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.sectionGap)) {
            Text(uiString(R.string.l10n_marker_editor_screen_add_a_reading_ed7708ee), style = NoopType.title2, color = Palette.textPrimary)
            Text(
                uiString(R.string.l10n_marker_editor_screen_type_in_a_number_from_your_c2f4ffb8),
                style = NoopType.subhead,
                color = Palette.textSecondary,
            )

            // --- Marker picker ---
            SectionHeader(
                stringResource(R.string.ja_ext_g08_marker_section_title),
                overline = stringResource(R.string.ja_ext_g08_marker_section_overline),
            )
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        addingCustom -> {
                            EditorField(stringResource(R.string.l10n_devices_screen_name_709a2322)) {
                                EditorTextField(
                                    customName,
                                    { customName = it },
                                    stringResource(R.string.ja_ext_g08_marker_name_placeholder),
                                )
                            }
                            EditorField(stringResource(R.string.ja_ext_g08_marker_unit_label)) {
                                EditorTextField(
                                    customUnit,
                                    { customUnit = it },
                                    stringResource(R.string.ja_ext_g08_marker_unit_placeholder),
                                )
                            }
                            LinkText(stringResource(R.string.ja_ext_g08_marker_back_to_list)) { addingCustom = false }
                        }
                        selection != null -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(labMarkerDisplayName(selection!!.key), style = NoopType.headline, color = Palette.textPrimary)
                                    Text(stringResource(labCategoryLabelRes(selection!!.category)), style = NoopType.footnote, color = Palette.textTertiary)
                                }
                                LinkText(stringResource(R.string.ja_ext_g08_marker_change)) {
                                    selection = null; valueText = ""; diastolicText = ""; unitChoice = 0; search = ""
                                }
                            }
                        }
                        else -> {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                placeholder = { Text(uiString(R.string.l10n_marker_editor_screen_search_markers_e_g_ldl_ferritin_66c17802), style = NoopType.body, color = Palette.textTertiary) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = Palette.textTertiary) },
                                singleLine = true,
                                colors = editorFieldColors(),
                                modifier = Modifier.fillMaxWidth().semantics { contentDescription = uiString(R.string.l10n_marker_editor_screen_search_markers_103981e0) },
                            )
                            CatalogList(search) { def ->
                                selection = def; unitChoice = 0
                            }
                            LinkText(stringResource(R.string.ja_ext_g08_marker_add_custom)) { addingCustom = true }
                        }
                    }
                }
            }

            // --- Reading inputs ---
            if (selection != null || addingCustom) {
                SectionHeader(
                    stringResource(R.string.ja_ext_g08_marker_reading_title),
                    overline = stringResource(R.string.ja_ext_g08_marker_reading_overline),
                )
                NoopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (isBloodPressure) {
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                EditorField(stringResource(R.string.ja_ext_g08_marker_systolic), modifier = Modifier.weight(1f)) {
                                    NumberBox(
                                        valueText,
                                        { valueText = it },
                                        stringResource(R.string.ja_ext_g08_marker_systolic_placeholder),
                                        "mmHg",
                                    )
                                }
                                EditorField(stringResource(R.string.ja_ext_g08_marker_diastolic), modifier = Modifier.weight(1f)) {
                                    NumberBox(
                                        diastolicText,
                                        { diastolicText = it },
                                        stringResource(R.string.ja_ext_g08_marker_diastolic_placeholder),
                                        "mmHg",
                                    )
                                }
                            }
                            Text(
                                uiString(R.string.l10n_marker_editor_screen_entered_together_stored_as_two_markers_af8f3ba0),
                                style = NoopType.footnote,
                                color = Palette.textTertiary,
                            )
                        } else {
                            EditorField(stringResource(R.string.l10n_health_screen_value_8dce170d)) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (unitOptions.size > 1) {
                                        SegmentedPillControl(
                                            items = unitOptions.indices.toList(),
                                            selection = unitChoice,
                                            label = { unitOptions[it] },
                                            onSelect = { unitChoice = it },
                                        )
                                    }
                                    NumberBox(
                                        valueText,
                                        { valueText = it },
                                        stringResource(R.string.ja_ext_g08_marker_value_placeholder),
                                        activeUnit,
                                    )
                                    if (unitOptions.size > 1 && activeUnit != canonicalUnit) {
                                        Text(
                                            uiString(R.string.l10n_marker_editor_screen_stored_as_canonicalunit_0bf7f702, canonicalUnit),
                                            style = NoopType.footnote,
                                            color = Palette.textTertiary,
                                        )
                                    }
                                }
                            }
                        }
                        EditorField(stringResource(R.string.l10n_marker_editor_screen_date_taken_76edfcab)) {
                            DateRow(takenAtMillis) { picked -> takenAtMillis = picked }
                        }
                        EditorField(stringResource(R.string.ja_ext_g08_marker_note_label)) {
                            EditorTextField(note, { note = it }, stringResource(R.string.ja_ext_g08_marker_note_placeholder))
                        }
                        EditorField(stringResource(R.string.ja_ext_g08_marker_ref_label)) {
                            EditorTextField(
                                referenceText,
                                { referenceText = it },
                                stringResource(R.string.ja_ext_g08_marker_ref_placeholder),
                            )
                        }
                        Text(
                            uiString(R.string.l10n_marker_editor_screen_noop_never_fills_this_in_it_7be9653b),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
            }

            Text(
                uiString(R.string.l10n_marker_editor_screen_lab_book_keeps_your_own_numbers_9085ce2c),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                LinkText(stringResource(R.string.ground_truth_cancel), color = Palette.textSecondary) { onDismiss() }
                Spacer(Modifier.weight(1f))
                Box(modifier = Modifier.width(160.dp)) {
                    PrimaryActionButton(stringResource(R.string.ground_truth_save), Icons.Filled.Add, enabled = drafts.isNotEmpty()) {
                        if (drafts.isNotEmpty()) onSave(drafts)
                    }
                }
            }
        }
    }
}

// MARK: - Catalog list

@Composable
private fun CatalogList(search: String, onPick: (MarkerDefinition) -> Unit) {
    val q = search.trim().lowercase(Locale.getDefault())
    val entries = MarkerCatalog.builtIn.map { def ->
        Triple(def, labMarkerDisplayName(def.key), stringResource(labCategoryLabelRes(def.category)))
    }
    val filtered = if (q.isEmpty()) {
        entries
    } else {
        entries.filter { (def, localizedName, _) ->
            localizedName.lowercase(Locale.getDefault()).contains(q) ||
                def.displayName.lowercase(Locale.US).contains(q) ||
                def.key.contains(q)
        }
    }
    // No inner verticalScroll — the enclosing bottom sheet already scrolls (a nested same-axis
    // scroll would conflict). The list renders in full inside that single scroll.
    Column {
        filtered.forEachIndexed { idx, (def, localizedName, categoryName) ->
            val a11yDesc = stringResource(
                R.string.l10n_marker_editor_screen_def_displayname_def_canonicalunit_e86ef8de,
                localizedName,
                def.canonicalUnit,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(def) }
                    .padding(vertical = 9.dp)
                    .semantics { contentDescription = a11yDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(localizedName, style = NoopType.subhead, color = Palette.textPrimary)
                    Text(categoryName, style = NoopType.footnote, color = Palette.textTertiary)
                }
                Text(def.canonicalUnit, style = NoopType.captionNumber, color = Palette.textSecondary)
            }
            if (idx < filtered.size - 1) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
            }
        }
        if (filtered.isEmpty()) {
            Text(uiString(R.string.l10n_marker_editor_screen_no_match_add_it_as_a_ad5c59ec), style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}

// MARK: - Date row (opens a DatePickerDialog capped at today)

@Composable
private fun DateRow(millis: Long, onPick: (Long) -> Unit) {
    val context = LocalContext.current
    val cal = remember(millis) { Calendar.getInstance().apply { timeInMillis = millis } }
    val label = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, Locale.getDefault())
        .format(java.util.Date(millis))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.surfaceInset)
            .border(1.dp, Palette.hairline, RoundedCornerShape(10.dp))
            .clickable {
                DatePickerDialog(
                    context,
                    { _, y, m, d ->
                        val c = Calendar.getInstance().apply {
                            timeInMillis = millis
                            set(Calendar.YEAR, y); set(Calendar.MONTH, m); set(Calendar.DAY_OF_MONTH, d)
                        }
                        onPick(c.timeInMillis)
                    },
                    cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH),
                ).apply { datePicker.maxDate = System.currentTimeMillis() }.show()
            }
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .semantics { contentDescription = uiString(R.string.l10n_marker_editor_screen_date_taken_76edfcab) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.CalendarMonth, contentDescription = null, tint = Palette.textTertiary, modifier = Modifier.width(16.dp))
        Text(label, style = NoopType.body, color = Palette.textPrimary)
    }
}

// MARK: - Small field builders

@Composable
private fun EditorField(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Overline(label)
        content()
    }
}

@Composable
private fun EditorTextField(value: String, onChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(placeholder, style = NoopType.body, color = Palette.textTertiary) },
        singleLine = true,
        colors = editorFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumberBox(value: String, onChange: (String) -> Unit, placeholder: String, unit: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(placeholder, style = NoopType.body, color = Palette.textTertiary) },
        trailingIcon = { Text(unit, style = NoopType.footnote, color = Palette.textTertiary, modifier = Modifier.padding(end = 10.dp)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = editorFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun LinkText(label: String, color: androidx.compose.ui.graphics.Color = Palette.accent, onClick: () -> Unit) {
    Text(
        label,
        style = NoopType.caption,
        color = color,
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
    )
}

@Composable
private fun editorFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Palette.textPrimary,
    unfocusedTextColor = Palette.textPrimary,
    cursorColor = Palette.accent,
    focusedBorderColor = Palette.accent,
    unfocusedBorderColor = Palette.hairline,
    focusedContainerColor = Palette.surfaceInset,
    unfocusedContainerColor = Palette.surfaceInset,
)

// MARK: - Unit handling (transparent mmol/L ↔ mg/dL switcher) — twin of Swift MarkerUnits

object MarkerUnits {
    /** mg/dL → canonical (mmol/L) factors for the dual-unit markers. Lipids 38.67, glucose 18.0,
     *  triglycerides 88.57. Byte-identical to the Swift MarkerUnits table. */
    private val mgdlToMmol: Map<String, Double> = mapOf(
        "total_cholesterol" to 1.0 / 38.67,
        "ldl" to 1.0 / 38.67,
        "hdl" to 1.0 / 38.67,
        "triglycerides" to 1.0 / 88.57,
        "fasting_glucose" to 1.0 / 18.0,
    )

    fun canonicalUnit(key: String, fallback: String): String =
        MarkerCatalog.definition(key)?.canonicalUnit ?: fallback

    /** Two entries (canonical + mg/dL) for dual-unit markers; otherwise the single canonical unit. */
    fun options(key: String, canonical: String): List<String> =
        if (mgdlToMmol.containsKey(key)) listOf(canonicalUnit(key, canonical), "mg/dL") else listOf(canonical)

    fun factorToCanonical(markerKey: String, from: String): Double? =
        if (from == "mg/dL") mgdlToMmol[markerKey] else null

    fun toCanonical(markerKey: String, value: Double, from: String): Double =
        factorToCanonical(markerKey, from)?.let { value * it } ?: value

    /**
     * A lower-cased, underscored slug for a custom marker name → its stable key. Delegates to the CSV
     * importer's `customKey` so a hand-added custom marker and an imported one always share one key.
     */
    fun slug(name: String): String = LabMarkerCsvImport.customKey(name).ifEmpty { "custom_" }
}

/** "yyyy-MM-dd" LOCAL day key for the reading's takenAt millis (the projection key). */
private fun labDayKey(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(millis))
