package com.noop.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetricExplanationSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sourceAndAvailabilityStayIndependentInLightAndDark() {
        val appearance = mutableStateOf(AppearanceMode.LIGHT)
        val candidate = vitalDetailExplanation(
            "93", "2026-12-01", "%", null, SPO2_CANDIDATE_ATTRIBUTION_SOURCE,
        )
        val imported = vitalDetailExplanation(
            "93", "2026-12-01", "%", null, "health-connect",
        ).copy(stale = true)
        composeRule.setContent {
            NoopTheme(appearance.value) {
                val state = rememberMetricExplanationState()
                Column {
                    MetricExplanationAction(MetricId.Spo2, candidate, state, Modifier.testTag("candidate"))
                    MetricExplanationAction(MetricId.Spo2, imported, state, Modifier.testTag("provider"))
                    MetricExplanationAction(
                        MetricId.Recovery,
                        MetricExplanationContext(availability = MetricAvailability.Calibrating),
                        state, Modifier.testTag("calibrating"),
                    )
                    MetricExplanationAction(
                        MetricId.Spo2,
                        MetricExplanationContext(availability = MetricAvailability.PermissionUnavailable),
                        state, Modifier.testTag("permission"),
                    )
                }
                MetricExplanationSheet(state)
            }
        }
        for (mode in listOf(AppearanceMode.LIGHT, AppearanceMode.DARK)) {
            composeRule.runOnIdle { appearance.value = mode }
            composeRule.onNodeWithTag("candidate").performClick()
            composeRule.onNodeWithText("Estimated").assertExists()
            composeRule.onNodeWithText("Unverified strap estimate. Use care", substring = true).assertExists()
            composeRule.onNodeWithText("Close").performClick()

            composeRule.onNodeWithTag("provider").performClick()
            composeRule.onNodeWithText("Imported").assertExists()
            composeRule.onNodeWithText("This reading is stale.").assertExists()
            composeRule.onNodeWithText("Unverified strap estimate. Use care", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("Close").performClick()

            composeRule.onNodeWithTag("calibrating").performClick()
            composeRule.onNodeWithText("Calibration is in progress.").assertExists()
            composeRule.onNodeWithText("Close").performClick()

            composeRule.onNodeWithTag("permission").performClick()
            composeRule.onNodeWithText("Required access is unavailable.").assertExists()
            composeRule.onNodeWithText("Calibration is in progress.").assertDoesNotExist()
            composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
                .performSemanticsAction(SemanticsActions.Dismiss)
            composeRule.onNodeWithText("Required access is unavailable.").assertDoesNotExist()
        }
    }

    @Test
    fun chartsReportTheReadingIndexAndSkipMissingBars() {
        var lineSelection: Int? = null
        var barSelection: Int? = null
        val readings = listOf(Double.NaN, 30.0, 40.0)
        composeRule.setContent {
            NoopTheme {
                Column {
                    LineChart(
                        readings, Modifier.fillMaxWidth().height(Metrics.chartHeight).testTag("line"),
                        selectionEnabled = true, onReadingSelected = { lineSelection = it },
                    )
                    BarChart(
                        readings, Modifier.fillMaxWidth().height(Metrics.chartHeight).testTag("bars"),
                        selectionEnabled = true, onReadingSelected = { barSelection = it },
                    )
                }
            }
        }
        composeRule.onNodeWithTag("line").performTouchInput { click(centerLeft + center / 10f) }
        composeRule.runOnIdle { assertEquals(1, lineSelection) }
        composeRule.onNodeWithTag("bars").performTouchInput { click(centerRight - center / 10f) }
        composeRule.runOnIdle { assertEquals(2, barSelection) }
        composeRule.onNodeWithTag("bars").performTouchInput { click(centerLeft + center / 10f) }
        composeRule.runOnIdle { assertNull(barSelection) }
    }

    @Test
    fun closeAndBackRestoreTheActualOpener() {
        composeRule.setContent {
            NoopTheme {
                val state = rememberMetricExplanationState()
                Column {
                    MetricExplanationAction(
                        MetricId.Hrv,
                        MetricExplanationContext(availability = MetricAvailability.Missing),
                        state,
                        Modifier.testTag("missing"),
                    )
                    MetricExplanationAction(
                        MetricId.Hrv,
                        MetricExplanationContext(
                            evidence = MetricMethodEvidence.AppleExportSdnn,
                            stale = true,
                        ),
                        state,
                        Modifier.testTag("imported"),
                    )
                }
                MetricExplanationSheet(state)
            }
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
        val imported = composeRule.onNodeWithTag("imported")
        imported.assertHeightIsAtLeast(Metrics.minTouchTarget)
            .assertWidthIsAtLeast(Metrics.minTouchTarget)
            .performClick()
        composeRule.onNodeWithText("Heart rate variability").assertExists()
        composeRule.onNodeWithText("Imported").assertExists()
        composeRule.onNodeWithText("This reading is stale.").assertExists()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasTestTag("imported") and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        imported.assertIsFocused()

        val missing = composeRule.onNodeWithTag("missing")
        missing.performClick()
        composeRule.onNodeWithText("No reading available.").assertExists()
        pressBack()
        composeRule.onNodeWithText("Heart rate variability").assertDoesNotExist()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasTestTag("missing") and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        missing.assertIsFocused()
    }
}
