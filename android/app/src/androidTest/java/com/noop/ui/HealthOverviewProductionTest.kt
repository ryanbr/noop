package com.noop.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HealthOverviewProductionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun productionOverviewOpensExistingRoutesAndRespectsHydrationPreference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val enabled = mutableStateOf(false)
        val opened = mutableListOf<Destination>()
        val vitals = mutableListOf<String>()
        compose.setContent {
            NoopTheme {
                HealthOverview(viewModel(), enabled.value, { opened += it }, { vitals += it })
            }
        }
        fun select(id: Int) {
            compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()
        }
        compose.onNodeWithText(context.getString(R.string.nav_hydration_enable_in_settings)).performScrollTo().assertExists()
        val name = context.getString(MetricExplanationRegistry[MetricId.SleepDuration].name)
        compose.onNodeWithContentDescription(context.getString(R.string.metric_explanation_about, name)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.metric_explanation_sleep_duration_meaning)).assertExists()
        compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
        select(R.string.nav_sleep)
        select(R.string.nav_vital_signs)
        select(R.string.health_overview_hrv)
        select(R.string.nav_stress)
        select(R.string.nav_hydration)
        select(R.string.l10n_health_screen_health_monitor_c4abc3fc)
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithText(context.getString(R.string.nav_hydration_enable_in_settings)).assertDoesNotExist()
        select(R.string.nav_hydration)
        compose.runOnIdle {
            assertEquals(listOf(Destination.Sleep, Destination.VitalSigns, Destination.Stress, Destination.Settings, Destination.Health, Destination.Hydration), opened)
            assertEquals(listOf("hrv"), vitals)
        }
    }
}
