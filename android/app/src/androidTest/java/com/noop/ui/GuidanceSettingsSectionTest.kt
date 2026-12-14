package com.noop.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.noop.R
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import com.noop.notif.GuidanceCategory
import com.noop.notif.GuidanceNotificationSettings
import com.noop.notif.QuietHoursMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class GuidanceSettingsSectionTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun categoriesAreIndependentAndFixedHoursCanProvideTheFallback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = GuidanceNotificationSettings.from(context)
        val phone = SmartAlarmStore.from(context)
        val windDown = WindDownStore.from(context)
        val originalMode = prefs.mode
        val originalFixed = prefs.fixedHours
        val originalRequest = prefs.requestedPermission
        val originalOptIns = GuidanceCategory.entries.associateWith(prefs::optedInAt)
        val originalPhone = phone.enabled
        val originalWindDown = windDown.enabled
        fun node(res: Int) = composeRule.onNodeWithText(context.getString(res))

        try {
            phone.enabled = false
            windDown.enabled = false
            prefs.mode = QuietHoursMode.FollowSleepSchedule
            prefs.fixedHours = null
            // The test changes app opt-ins without opening an OS permission dialog.
            prefs.requestedPermission = true
            GuidanceCategory.entries.forEach { prefs.setOptedIn(it, false, Instant.now()) }

            composeRule.setContent {
                NoopTheme(AppearanceMode.DARK) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        GuidanceSettingsSection(viewModel())
                    }
                }
            }

            val goal = node(R.string.guidance_notifications_goal)
            val daily = node(R.string.guidance_notifications_daily)
            goal.assertIsOff().performClick().assertIsOn()
            daily.assertIsOff().performClick().assertIsOn()
            goal.performClick().assertIsOff()
            daily.assertIsOn()

            node(R.string.guidance_notifications_paused_follow).performScrollTo().assertIsDisplayed()
            capture("guidance-paused.png")
            node(R.string.guidance_notifications_set_fixed).performScrollTo().performClick()
            node(R.string.guidance_notifications_save).performScrollTo().performClick()
            node(R.string.guidance_notifications_fallback).performScrollTo().assertIsDisplayed()
            capture("guidance-fixed-fallback.png")
            node(R.string.guidance_notifications_fixed).performScrollTo().performClick()
            node(R.string.guidance_notifications_fallback).assertDoesNotExist()
            node(R.string.guidance_notifications_change_fixed).performScrollTo().assertIsDisplayed()
        } finally {
            composeRule.runOnIdle {
                phone.enabled = originalPhone
                windDown.enabled = originalWindDown
                prefs.mode = originalMode
                prefs.fixedHours = originalFixed
                prefs.requestedPermission = originalRequest
                originalOptIns.forEach { (category, instant) ->
                    prefs.setOptedIn(category, false, Instant.now())
                    if (instant != null) prefs.setOptedIn(category, true, instant)
                }
            }
        }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureFeature010") != "true") return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screenshot = composeRule.onRoot().captureToImage().asAndroidBitmap()
        try {
            File(context.filesDir, name).outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            screenshot.recycle()
        }
    }
}
