package com.noop.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.BuildConfig
import com.noop.R
import com.noop.analytics.WorkoutSport
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutRecorderProductionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun demoRecorderShowsUnavailableMetricsAndPreservesPauseAndDiscard() {
        assumeTrue(BuildConfig.ENABLE_DEMO)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        lateinit var vm: AppViewModel
        compose.setContent {
            vm = viewModel()
            var started by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                vm.startWorkout(WorkoutSport.all.first { it.name == "Running" }, gpsEnabled = false)
                started = true
            }
            NoopTheme {
                if (started) LiveWorkoutScreen(vm, onClose = { started = false })
            }
        }
        try {
            compose.onNodeWithText(context.getString(R.string.workout_live_hr_unavailable)).assertExists()
            compose.onNodeWithText(context.getString(R.string.workout_live_effort_unavailable)).assertExists()
            compose.onNodeWithText(context.getString(R.string.workout_live_gps_off)).assertExists()
            compose.waitForIdle()
            // Screenshot of the production recorder with a test-only unpaired session.
            instrumentation.uiAutomation.executeShellCommand("screencap -p /sdcard/Download/noop007-live.png").use { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
            }
            compose.onNodeWithText(context.getString(R.string.workout_action_pause)).performScrollTo().performClick()
            compose.onNodeWithText(context.getString(R.string.workout_action_resume)).assertExists()
            compose.onNodeWithText(context.getString(R.string.workout_action_resume)).performClick()
            compose.onNodeWithText(context.getString(R.string.workout_action_delete)).performClick()
            compose.onNodeWithText(context.getString(R.string.workout_delete_title)).assertExists()
            compose.onNode(hasText(context.getString(R.string.workout_action_delete)) and hasAnyAncestor(isDialog())).performClick()
            compose.runOnIdle { check(vm.activeWorkout.value == null) }
        } finally {
            compose.runOnIdle { if (vm.activeWorkout.value != null) vm.discardWorkout() }
        }
    }
}
