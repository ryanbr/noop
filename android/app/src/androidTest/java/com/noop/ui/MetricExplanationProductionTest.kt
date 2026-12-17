package com.noop.ui

import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.AppleDaily
import com.noop.data.DemoSeeder
import com.noop.data.WhoopRepository
import com.noop.data.WhoopDatabase
import com.noop.data.MetricSeriesRow
import com.noop.ingest.NutritionCsvImporter
import com.noop.ingest.HealthConnectImporter
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetricExplanationProductionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fitnessAgeDetailIdentifiesTheStoredEstimate() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = WhoopRepository.from(context)
        val source = "my-whoop-noop"
        val metric = "fitness_age"
        val day = LocalDate.now().toString()
        val original = runBlocking {
            repo.metricSeries(source, metric, day, day).also {
                repo.upsertMetricSeries(listOf(MetricSeriesRow(source, day, metric, 42.0)))
            }
        }
        try {
            compose.setContent { NoopTheme { VitalDetailScreen(viewModel(), "fitness_age") } }
            awaitReading("42")
            val name = context.getString(MetricExplanationRegistry[MetricId.FitnessAge].name)
            compose.onNodeWithContentDescription(context.getString(R.string.metric_explanation_about, name)).performClick()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_estimated)).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_fitness_age_meaning)).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
        } finally {
            runBlocking {
                repo.deleteMetricSeriesPoint(source, day, metric)
                repo.upsertMetricSeries(original)
            }
        }
    }

    @Test
    fun sparseExploreUsesCalendarWindowAndShowsImportedSource() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = WhoopRepository.from(context)
        val today = LocalDate.now()
        val source = NutritionCsvImporter.SOURCE_ID
        val metric = "protein_g"
        val rows = listOf(
            MetricSeriesRow(source, today.minusDays(16).toString(), metric, 80.0),
            MetricSeriesRow(source, today.minusDays(12).toString(), metric, 100.0),
        )
        val original = runBlocking {
            repo.metricSeries(source, metric, "0000-01-01", "9999-12-31").also {
                repo.deleteMetricSeries(source, metric)
                repo.upsertMetricSeries(rows)
            }
        }
        try {
            compose.setContent { NoopTheme { TrendsExploreScreen(viewModel()) } }
            val protein = context.getString(R.string.explore_metric_protein)
            val picker = context.getString(R.string.explore_pick_metric)
            compose.onNodeWithContentDescription(picker).performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText(protein).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(protein).performScrollTo().performClick()
            compose.onNodeWithText("W").performClick()
            val widened = context.getString(R.string.metric_explanation_explore_widened_caption, 2, "M")
            awaitReading(widened)
            val detail = context.getString(R.string.metric_explanation_open_detail, protein)
            compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(detail))
            compose.onNodeWithText(detail).performClick()
            compose.onNodeWithContentDescription(context.getString(R.string.metric_explanation_about, protein)).performClick()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_nutrition_import)).assertExists()
            compose.onNodeWithText(context.getString(
                R.string.metric_explanation_explore_calendar_window,
                30, today.minusDays(29).toString(), today.toString(),
            )).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_explore_widened, "M")).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
        } finally {
            runBlocking {
                repo.deleteMetricSeries(source, metric)
                repo.upsertMetricSeries(original)
            }
        }
    }

    @Test
    fun activeEnergyDetailReportsTheActualWinningImportedRow() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = WhoopRepository.from(context)
        val day = LocalDate.now().toString()
        val original = runBlocking {
            DemoSeeder.seedIfEmpty(repo, context)
            listOf("apple-health", "health-connect").associateWith { source ->
                repo.appleDaily(source, day, day).firstOrNull()
            }
        }
        val generation = mutableIntStateOf(0)
        val name = context.getString(MetricExplanationRegistry[MetricId.ActiveEnergy].name)
        val opener = context.getString(R.string.metric_explanation_about, name)
        try {
            runBlocking {
                repo.upsertAppleDaily(listOf(
                    (original["apple-health"] ?: AppleDaily("apple-health", day)).copy(activeKcal = null),
                    (original["health-connect"] ?: AppleDaily("health-connect", day)).copy(activeKcal = 9876.0),
                ))
            }
            compose.setContent {
                NoopTheme {
                    key(generation.intValue) { VitalDetailScreen(viewModel(), "active_kcal") }
                }
            }
            awaitReading("9876")
            val healthConnectCount = compose.onAllNodesWithText(context.getString(R.string.today_source_health_connect)).fetchSemanticsNodes().size
            compose.onNodeWithContentDescription(opener).performClick()
            compose.onAllNodesWithText(context.getString(R.string.today_source_health_connect)).assertCountEquals(healthConnectCount + 1)
            compose.onNodeWithText(context.getString(R.string.metric_explanation_imported)).assertExists()
            compose.onAllNodesWithText(day)[0].assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()

            runBlocking {
                repo.upsertAppleDaily(listOf(
                    (original["apple-health"] ?: AppleDaily("apple-health", day)).copy(activeKcal = 8765.0),
                ))
            }
            compose.runOnIdle { generation.intValue++ }
            awaitReading("8765")
            val appleCount = compose.onAllNodesWithText(context.getString(R.string.today_source_apple_health)).fetchSemanticsNodes().size
            compose.onNodeWithContentDescription(opener).performClick()
            compose.onAllNodesWithText(context.getString(R.string.today_source_apple_health)).assertCountEquals(appleCount + 1)
            compose.onNodeWithText(context.getString(R.string.metric_explanation_imported)).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
        } finally {
            runBlocking {
                repo.upsertAppleDaily(original.values.filterNotNull())
                for ((source, row) in original) {
                    if (row == null) {
                        WhoopDatabase.get(context).openHelper.writableDatabase.execSQL(
                            "DELETE FROM appleDaily WHERE deviceId = ? AND day = ?", arrayOf(source, day),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun vitalDetailReportsARealDeniedHealthConnectReadGrantWhenAvailable() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(HealthConnectImporter.sdkStatus(context) == HealthConnectClient.SDK_AVAILABLE)
        val permission = healthConnectMetricPermission(MetricId.Hrv)!!
        val granted = runBlocking {
            runCatching { HealthConnectImporter.client(context).permissionController.getGrantedPermissions() }.getOrNull()
        }
        assumeTrue(granted != null && permission !in granted)
        val preferences = context.getSharedPreferences(NoopPrefs.NAME, android.content.Context.MODE_PRIVATE)
        val categoryKey = "noop.hc.importCategories"
        val signatureKey = "noop.hc.permissionSignature"
        val previousCategories = preferences.getStringSet(categoryKey, null)?.toSet()
        val previousSignature = preferences.getString(signatureKey, null)
        val recovery = setOf(HealthConnectImporter.ImportCategory.RECOVERY)
        HealthConnectImporter.setSelectedCategories(context, recovery)
        HealthConnectImporter.markPermissionsAsked(context, recovery)
        val denied = AtomicBoolean(false)
        try {
            compose.setContent {
                NoopTheme {
                    val observed = rememberHealthConnectMetricAccessUnavailable(MetricId.Hrv)
                    SideEffect { denied.set(observed) }
                    VitalDetailScreen(viewModel(), "hrv")
                }
            }
            compose.waitUntil(10_000) { denied.get() }
            val name = context.getString(MetricExplanationRegistry[MetricId.Hrv].name)
            compose.onNodeWithContentDescription(context.getString(R.string.metric_explanation_about, name)).performClick()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_health_connect_access)).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
        } finally {
            preferences.edit().apply {
                if (previousCategories == null) remove(categoryKey) else putStringSet(categoryKey, previousCategories)
                if (previousSignature == null) remove(signatureKey) else putString(signatureKey, previousSignature)
            }.commit()
        }
    }

    private fun awaitReading(value: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(value, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
