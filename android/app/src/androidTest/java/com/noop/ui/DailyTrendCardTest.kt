package com.noop.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.DemoSeeder
import com.noop.data.WhoopRepository
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DailyTrendCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun changesPeriodWithoutWideningAndInspectsStoredValuesInBothStyles() {
        val today = LocalDate.of(2026, 12, 11)
        val points = listOf(DailyTrendPoint(today.minusDays(12), 42.0), DailyTrendPoint(today.minusDays(9), 0.0))
        val period = mutableStateOf<Int?>(30)
        val bar = mutableStateOf(false)
        composeRule.setContent {
            NoopTheme(if (bar.value) AppearanceMode.LIGHT else AppearanceMode.DARK) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DailyTrendSelector(DailyTrendMetric.Hrv, {}, period.value) { period.value = it }
                    DailyTrendCard("HRV", "ms", dailyTrendWindow(points, today, period.value),
                        Palette.metricPurple, bar.value, { it.toInt().toString() }, "my-whoop",
                        explanationMetric = MetricId.Hrv)
                }
            }
        }

        composeRule.onNodeWithText("· 0 ms ·", substring = true).assertExists()
        captureDemoFixture("006-sparse-dark")
        composeRule.onNodeWithText("Previous reading").performScrollTo().performClick()
        composeRule.onNodeWithText("· 42 ms ·", substring = true).assertExists()
        composeRule.onNodeWithText("Previous reading").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("About HRV").performScrollTo().performClick()
        val explanationContent = hasAnyAncestor(hasAnyDescendant(hasText("Unit or scale")))
        composeRule.onNode(hasText("42") and explanationContent).assertExists()
        composeRule.onNode(hasText("ms") and explanationContent).assertExists()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.runOnIdle { bar.value = true }
        composeRule.onNodeWithText("Next reading").performScrollTo().performClick()
        composeRule.onNodeWithText("· 0 ms ·", substring = true).assertExists()
        composeRule.onNodeWithText("HRV (ms)").performScrollTo()
        captureDemoFixture("006-sparse-bar-light")

        composeRule.onNodeWithText("7 days").performScrollTo().performClick()
        composeRule.onNodeWithText("No readings in this period.").assertExists()
        composeRule.onNodeWithText("Previous reading").assertDoesNotExist()
        captureDemoFixture("006-empty-light")
        composeRule.onNodeWithContentDescription("About HRV").performScrollTo().performClick()
        composeRule.onNodeWithText("No reading available.").assertExists()
        composeRule.onNodeWithText("Reading").assertDoesNotExist()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithText("30 days").performScrollTo().performClick()
        composeRule.onNodeWithText("· 0 ms ·", substring = true).assertExists()
    }

    private fun captureDemoFixture(name: String, wholeScreen: Boolean = false) {
        if (!BuildConfig.ENABLE_DEMO) return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        composeRule.waitForIdle()
        val screenshot = if (wholeScreen) checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            else composeRule.onRoot().captureToImage().asAndroidBitmap()
        try {
            File(context.filesDir, "$name.png").outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }

    @Test
    fun productionTrendsRetainsSelectorsDetailsAndAccessibleReadings() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = WhoopRepository.from(context)
        runBlocking { DemoSeeder.seedIfEmpty(repo, context) }
        val appearance = mutableStateOf(AppearanceMode.DARK)
        val fontScale = mutableStateOf(1f)
        composeRule.setContent {
            NoopTheme(appearance.value) {
                val config = Configuration(LocalConfiguration.current).apply { this.fontScale = fontScale.value }
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale.value),
                    LocalConfiguration provides config,
                ) {
                    AppRoot()
                }
            }
        }
        val tab = hasText("Trends") and hasClickAction()
        composeRule.waitUntil(15_000) { composeRule.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNode(tab).performClick()
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Selected reading").fetchSemanticsNodes().isNotEmpty()
        }
        for (metric in DailyTrendMetric.entries) {
            composeRule.onNodeWithText("Metric").performScrollTo().performClick()
            val name = context.getString(metric.title)
            // The currently selected option also exists in the selector behind the open menu.
            composeRule.onAllNodesWithText(name).onLast().performClick()
            for (period in listOf(7, 30, 90)) {
                composeRule.onNodeWithText("$period days").performScrollTo().performClick()
                composeRule.onNodeWithText("$period days").assertIsSelected()
                composeRule.waitUntil(15_000) {
                    composeRule.onAllNodesWithText("Selected reading").fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onNodeWithText("Metric").performScrollTo()
                composeRule.onNodeWithText(name).assertExists()
            }
        }
        val hrv = context.getString(DailyTrendMetric.Hrv.title)
        composeRule.onNodeWithText("Metric").performClick()
        composeRule.onAllNodesWithText(hrv).onLast().performClick()
        var morePeriodLabel = "More periods"
        for (longPeriod in listOf("180 days", "365 days", "All history")) {
            composeRule.onNodeWithText(morePeriodLabel).performClick()
            composeRule.onAllNodesWithText(longPeriod).onLast().performClick()
            composeRule.onNodeWithText(longPeriod).assertExists()
            morePeriodLabel = longPeriod
        }
        composeRule.onNodeWithText("7 days").performClick()
        composeRule.onNodeWithText("Metric").performScrollTo()
        captureDemoFixture("006-trends-dark-7-hrv", wholeScreen = true)

        composeRule.onAllNodesWithText("Previous reading").onFirst().performScrollTo().performClick()
        captureDemoFixture("006-trends-dark-selected", wholeScreen = true)
        composeRule.onNodeWithContentDescription("About $hrv").performScrollTo().performClick()
        composeRule.onNodeWithText(context.getString(R.string.metric_explanation_hrv_meaning)).assertExists()
        captureDemoFixture("006-trends-explanation", wholeScreen = true)
        composeRule.onNodeWithText("Close").performClick()
        composeRule.onNodeWithText("View $hrv details").performScrollTo().performClick()
        composeRule.onNodeWithText("Metric").assertDoesNotExist()
        pressBack()
        composeRule.onNodeWithText("Metric").performScrollTo()
        composeRule.onNodeWithText(hrv).assertExists()
        composeRule.onNodeWithText("7 days").assertIsSelected()

        composeRule.runOnIdle { appearance.value = AppearanceMode.LIGHT }
        captureDemoFixture("006-trends-light-7-hrv", wholeScreen = true)
        composeRule.runOnIdle { fontScale.value = 1.8f }
        composeRule.onNodeWithText("Metric").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("7 days").performClick()
        composeRule.onNodeWithText("30 days").performClick()
        composeRule.onNodeWithText("30 days").performClick()
        composeRule.onNodeWithText("7 days").performClick()
        captureDemoFixture("006-trends-light-180-chart", wholeScreen = true)
        composeRule.onAllNodesWithText("Previous reading").onFirst().performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Next reading").onFirst().assertIsDisplayed()
        captureDemoFixture("006-trends-light-180-reading", wholeScreen = true)

        composeRule.runOnIdle { fontScale.value = 1f }
        repeat(4) {
            if (composeRule.onAllNodesWithText("Week in review", ignoreCase = true).fetchSemanticsNodes().isEmpty()) {
                composeRule.onRoot().performTouchInput { swipeUp() }
            }
        }
        composeRule.onAllNodesWithText("Week in review", ignoreCase = true).onFirst().performScrollTo().assertIsDisplayed()
        captureDemoFixture("006-trends-week-review", wholeScreen = true)
    }

    @Test
    fun seededReadoutsMatchStoredDemoReadings() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = WhoopRepository.from(context)
        val seed = runBlocking {
            DemoSeeder.seedIfEmpty(repo, context)
            val rows = repo.daysMerged("my-whoop")
            // Demo seeding is intentionally one-time; its latest stored date can precede today.
            val today = LocalDate.parse(rows.maxOf { it.day })
            val rest = repo.resolvedSeries(
                "sleep_performance", "my-whoop", today.minusDays(6).toString(), today.toString(),
            ).points
            val storedRest = repo.metricSeries("my-whoop", "sleep_performance", today.toString(), today.toString())
                .single().value
            Triple(rows, rest, storedRest)
        }
        val (rows, rest, storedRest) = seed
        val today = LocalDate.parse(rows.maxOf { it.day })
        val latest = rows.single { it.day == today.toString() }
        val selection = mutableStateOf(DailyTrendMetric.Charge to EffortScale.HUNDRED)
        fun unit(metric: DailyTrendMetric, scale: EffortScale) = when (metric) {
            DailyTrendMetric.Charge, DailyTrendMetric.Rest -> "/100"
            DailyTrendMetric.Effort -> "/${UnitFormatter.effortScaleMax(scale)}"
            DailyTrendMetric.Hrv -> "ms"
            DailyTrendMetric.RestingHr -> "bpm"
        }
        fun display(metric: DailyTrendMetric, value: Double, scale: EffortScale) =
            if (metric == DailyTrendMetric.Effort) UnitFormatter.effortDisplay(value, scale)
            else value.roundToInt().toString()

        composeRule.setContent {
            NoopTheme {
                val (metric, scale) = selection.value
                val points = if (metric == DailyTrendMetric.Rest) {
                    rest.map { DailyTrendPoint(LocalDate.parse(it.day), it.value, it.source) }
                } else {
                    rows.mapNotNull { row ->
                        metric.value(row)?.let { DailyTrendPoint(LocalDate.parse(row.day), it) }
                    }
                }
                DailyTrendCard(
                    stringResource(metric.title), unit(metric, scale), dailyTrendWindow(points, today, 7),
                    Palette.accent, bar = false, format = { display(metric, it, scale) }, activeDevice = "my-whoop",
                )
            }
        }
        val cases = listOf(
            DailyTrendMetric.Charge to checkNotNull(latest.recovery),
            DailyTrendMetric.Effort to checkNotNull(latest.strain),
            DailyTrendMetric.Rest to storedRest,
            DailyTrendMetric.Hrv to checkNotNull(latest.avgHrv),
            DailyTrendMetric.RestingHr to checkNotNull(latest.restingHr).toDouble(),
        )
        for ((metric, value) in cases) {
            val scales = if (metric == DailyTrendMetric.Effort) EffortScale.entries else listOf(EffortScale.HUNDRED)
            for (scale in scales) {
                composeRule.runOnIdle { selection.value = metric to scale }
                val expected = "· ${display(metric, value, scale)} ${unit(metric, scale)} · Demo data"
                composeRule.onNodeWithText(expected, substring = true).assertExists()
            }
        }
    }
}
