package com.noop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.data.DemoSeeder
import com.noop.data.WhoopRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import kotlin.math.abs
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TodayDashboardLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun normalTextKeepsThreeScoresOnOneRow() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { DemoSeeder.seedIfEmpty(WhoopRepository.from(context), context) }
        val prefs = NoopPrefs.of(context)
        val keys = listOf("today.sectionOrder", "today.hiddenSections")
        val previous = keys.associateWith { prefs.getString(it, null) }
        TodayLayoutPrefs.setOrder(context, TodaySection.defaultOrder)
        TodayLayoutPrefs.setHidden(context, emptyList())
        try {
            compose.setContent {
                NoopTheme(AppearanceMode.DARK) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
                        TodayScreen(viewModel = viewModel())
                    }
                }
            }
            compose.onNodeWithText("Today").assertIsDisplayed()
            repeat(5) {
                if (compose.onAllNodesWithText("Effort").fetchSemanticsNodes().isEmpty()) {
                    compose.onRoot().performTouchInput { swipeUp() }
                }
            }
            val charge = compose.onAllNodesWithText("Charge")[0].assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
            val rest = compose.onAllNodesWithText("Rest")[0].assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
            val effort = compose.onAllNodesWithText("Effort")[0].assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
            val labelTolerance = Metrics.space24.value * context.resources.displayMetrics.density
            assertTrue(charge.x < rest.x && rest.x < effort.x)
            assertTrue(abs(charge.y - rest.y) < labelTolerance)
            assertTrue(abs(charge.y - effort.y) < labelTolerance)
        } finally {
            prefs.edit().apply {
                previous.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
            }.commit()
        }
    }
}
