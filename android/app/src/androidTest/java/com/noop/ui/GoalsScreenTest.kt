package com.noop.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.data.DemoSeeder
import com.noop.data.GoalStore
import com.noop.data.WhoopDatabase
import com.noop.data.WhoopRepository
import com.noop.data.WorkoutRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class GoalsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun createsValidatesCountsLateRoomWriteEditsPausesResumesAndDeletes() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = WhoopDatabase.get(context)
        val store = GoalStore(db)
        val originalIds = runBlocking {
            DemoSeeder.seedIfEmpty(WhoopRepository.from(context), context)
            store.goals.first().map { it.goal.id }.toSet()
        }
        var workout: WorkoutRow? = null
        val appearance = mutableStateOf(AppearanceMode.DARK)
        val fontScale = mutableFloatStateOf(1f)
        try {
            compose.setContent {
                NoopTheme(appearance.value) {
                    val density = Density(LocalDensity.current.density, fontScale.floatValue)
                    CompositionLocalProvider(LocalDensity provides density) { GoalsScreen(viewModel()) }
                }
            }
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasText("Create goal") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Create goal").performClick()
            compose.onNodeWithText("Minimum workouts").performTextReplacement("0")
            compose.onNodeWithText("Enter a positive whole number.").assertIsDisplayed()
            compose.onNodeWithText("Save").assertIsNotEnabled()
            compose.onNodeWithText("Minimum workouts").performTextReplacement("73")
            compose.onNodeWithText("Save").performClick()
            awaitText("Target · at least 73 workouts per week")
            compose.onNodeWithText("Active goals").assertExists()
            compose.onNodeWithText("Source: Workout history · ${ZoneId.systemDefault().id}").assertExists()
            compose.onNodeWithText("No qualifying workout records").performScrollTo().assertIsDisplayed()
            capture("008-dark-empty.png")

            workout = runBlocking {
                val start = Instant.now().epochSecond + 1
                val row = WorkoutRow("activity-file", start, start + 1, "Tennis", "activity-file")
                while (Instant.now().epochSecond <= row.endTs) delay(100)
                db.whoopDao().upsertWorkouts(listOf(row))
                row
            }
            awaitText("1 saved workout counted")
            compose.onNodeWithText("72 remaining").assertExists()
            compose.onNodeWithText("1 saved workout counted").performScrollTo().assertIsDisplayed()
            val goalTitle = context.getString(R.string.goal_workout_type)
            val detailLabel = context.getString(R.string.metric_explanation_open_detail, goalTitle)
            val infoLabel = context.getString(R.string.metric_explanation_about, goalTitle)
            compose.onNodeWithContentDescription(infoLabel).assertDoesNotExist()
            compose.onNodeWithText(detailLabel).performScrollTo().performClick()
            compose.onNodeWithContentDescription(infoLabel).performClick()
            compose.onNodeWithText(context.getString(R.string.goal_count_rule)).assertExists()
            compose.onNodeWithText(context.getString(R.string.metric_explanation_close)).performClick()
            compose.onNodeWithContentDescription(infoLabel).assertExists()
            pressBack()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription(infoLabel).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithText(detailLabel).assertExists()
            capture("008-dark-progress.png")
            compose.runOnIdle { appearance.value = AppearanceMode.LIGHT }
            compose.waitUntil(5_000) { Palette.isLight }
            capture("008-light-progress.png")
            val progressNode = compose.onNodeWithText("1 saved workout counted")
            val defaultHeight = progressNode.fetchSemanticsNode().boundsInRoot.height
            compose.runOnIdle {
                appearance.value = AppearanceMode.LIGHT
                fontScale.floatValue = 1.5f
            }
            compose.onNodeWithText("1 saved workout counted").performScrollTo().assertIsDisplayed()
            compose.waitUntil(5_000) {
                Palette.isLight && progressNode.fetchSemanticsNode().boundsInRoot.height > defaultHeight
            }
            capture("008-light-large-progress.png")
            compose.onNodeWithText("Edit target").performScrollTo().performClick()
            compose.onNodeWithText("Minimum workouts").performTextReplacement("74")
            compose.onNodeWithText("Save").performClick()
            awaitText("Next week · Target · at least 74 workouts per week")
            compose.onNodeWithText("Pause").performScrollTo().performClick()
            awaitText("Goal paused")
            compose.onNodeWithText("Paused goals").assertExists()
            compose.onNodeWithText("72 remaining").assertDoesNotExist()
            capture("008-light-large-paused.png")
            compose.runOnIdle {
                appearance.value = AppearanceMode.DARK
                fontScale.floatValue = 1f
            }
            compose.onNodeWithText("Goal paused").performScrollTo().assertIsDisplayed()
            capture("008-dark-paused.png")
            compose.onNodeWithText("Resume").performScrollTo().performClick()
            awaitText("Pause")

            compose.onNodeWithText("Delete").performScrollTo().performClick()
            compose.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(10_000) {
                runBlocking { store.goals.first().all { it.goal.id in originalIds } }
            }
        } finally {
            runBlocking {
                store.goals.first().filter { it.goal.id !in originalIds }.forEach { store.delete(it.goal.id) }
                workout?.let { db.whoopDao().deleteWorkoutByKey(it.deviceId, it.startTs, it.sport) }
            }
        }
    }

    @Test
    fun groupsActiveAndPausedGoalsAndRetainsHistory() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = WhoopDatabase.get(context)
        val store = GoalStore(db)
        val zone = ZoneId.of("Europe/Berlin")
        val now = Instant.now()
        val originalIds = runBlocking {
            DemoSeeder.seedIfEmpty(WhoopRepository.from(context), context)
            store.goals.first().map { it.goal.id }.toSet()
        }
        val appearance = mutableStateOf(AppearanceMode.DARK)
        try {
            runBlocking {
                store.create(3, now.minusSeconds(8 * 86400), zone)
                store.create(1, now, zone)
                val pausedId = store.goals.first().first { it.goal.id !in originalIds && it.goal.createdAt == now.toEpochMilli() }.goal.id
                store.setPaused(pausedId, true, now)
            }
            compose.setContent {
                NoopTheme(appearance.value) { AppRoot() }
            }
            val goalTab = hasText("Goals") and hasClickAction()
            compose.waitUntil(15_000) { compose.onAllNodes(goalTab).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(goalTab).performClick()
            awaitText("Active goals")
            awaitText("Paused goals")
            awaitText("View previous week")
            compose.onNodeWithText("Target · at least 3 workouts per week").performScrollTo().assertIsDisplayed()
            capture("008-dark-active-group.png")
            compose.onNodeWithText("Resume").performScrollTo().assertIsDisplayed()
            capture("008-dark-paused-group.png")
            compose.onNodeWithText("View previous week").performScrollTo().performClick()
            awaitText("Newer week")
            compose.onNodeWithText("Newer week").performScrollTo().performClick()
            awaitText("View previous week")
            compose.runOnIdle { appearance.value = AppearanceMode.LIGHT }
            compose.waitUntil(5_000) { Palette.isLight }
            compose.onNodeWithText("Active goals").performScrollTo().assertIsDisplayed()
            capture("008-light-active-group.png")
            compose.onNodeWithText("Resume").performScrollTo().assertIsDisplayed()
            capture("008-light-paused-group.png")
        } finally {
            runBlocking { store.goals.first().filter { it.goal.id !in originalIds }.forEach { store.delete(it.goal.id) } }
        }
    }

    @Test
    fun stageGoalForProcessRestart() {
        assumeTrue(BuildConfig.ENABLE_DEMO && InstrumentationRegistry.getArguments().getString("goalRestart") == "stage")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.filesDir, "008-restart-goal.txt")
        runBlocking {
            val store = GoalStore(WhoopDatabase.get(context))
            fixture.takeIf { it.isFile }?.readText()?.toLongOrNull()?.let { store.delete(it) }
            store.create(67, Instant.now(), ZoneId.systemDefault())
            fixture.writeText(store.goals.first().maxOf { it.goal.id }.toString())
        }
    }

    @Test
    fun showsSavedTargetAfterProcessRestart() {
        assumeTrue(BuildConfig.ENABLE_DEMO && InstrumentationRegistry.getArguments().getString("goalRestart") == "verify")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.filesDir, "008-restart-goal.txt")
        val id = fixture.readText().toLong()
        try {
            compose.setContent {
                NoopTheme { GoalsScreen(viewModel()) }
            }
            awaitText("Target · at least 67 workouts per week")
            compose.onNodeWithText("Target · at least 67 workouts per week").performScrollTo().assertIsDisplayed()
            capture("008-restarted.png")
        } finally {
            runBlocking { GoalStore(WhoopDatabase.get(context)).delete(id) }
            fixture.delete()
        }
    }

    @Test
    fun primaryGoalsTabOpensTheProductionScreen() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        compose.setContent {
            NoopTheme(AppearanceMode.LIGHT) {
                val density = Density(LocalDensity.current.density, 1.5f)
                CompositionLocalProvider(LocalDensity provides density) { AppRoot() }
            }
        }
        val goalTab = hasText("Goals") and hasClickAction()
        compose.waitUntil(15_000) {
            compose.onAllNodes(goalTab).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(goalTab).performClick()
        awaitText("Create goal")
        compose.onNodeWithText("Create goal").assertIsDisplayed()
        capture("008-primary-tab.png")
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureGoals") != "true") return
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            File(instrumentation.targetContext.filesDir, name).outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
