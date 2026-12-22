package com.noop.ui

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DesignStateMessageTest {
    private fun hasStateDescription(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stateMessageExposesContentAndActionInBothThemes() {
        val appearance = mutableStateOf(AppearanceMode.DARK)
        var clicks = 0
        composeRule.setContent {
            NoopTheme(appearance.value) {
                DesignStateMessage(
                    kind = DesignMessageKind.Stale,
                    title = "Stored data is out of date",
                    stateDescription = "Stale data",
                    body = "Last updated yesterday",
                    actionLabel = "Retry",
                    onAction = { clicks++ },
                )
            }
        }

        composeRule.onNode(hasStateDescription("Stale data")).assertExists()
        composeRule.onNodeWithText("Stored data is out of date").assertExists()
        composeRule.onNodeWithText("Last updated yesterday").assertExists()
        composeRule.onNode(hasClickAction())
            .assertHeightIsAtLeast(Metrics.minTouchTarget)
            .assertWidthIsAtLeast(Metrics.minTouchTarget)
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.runOnIdle { assertEquals(1, clicks) }

        composeRule.runOnIdle { appearance.value = AppearanceMode.LIGHT }
        composeRule.waitForIdle()
        composeRule.onNode(hasStateDescription("Stale data")).assertExists()
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.runOnIdle { assertEquals(2, clicks) }
    }

    @Test
    fun allMessageKindsRenderWithoutAnAction() {
        composeRule.setContent {
            NoopTheme {
                Column {
                    DesignMessageKind.entries.forEach { kind ->
                        DesignStateMessage(
                            kind = kind,
                            title = "${kind.name} state",
                            stateDescription = kind.name,
                        )
                    }
                }
            }
        }

        DesignMessageKind.entries.forEach { kind ->
            composeRule.onNode(hasStateDescription(kind.name)).assertExists()
        }
    }

    @Test
    fun stateUpdatesWithoutMovingKeyboardFocus() {
        val loading = mutableStateOf(true)
        composeRule.setContent {
            NoopTheme {
                Column {
                    NoopButton(text = "Previous action", onClick = {})
                    DesignStateMessage(
                        kind = if (loading.value) DesignMessageKind.Loading else DesignMessageKind.Empty,
                        title = if (loading.value) "Checking for samples" else "No samples",
                        stateDescription = if (loading.value) "Loading" else "Empty",
                        actionLabel = "Retry",
                        onAction = {},
                    )
                    NoopButton(text = "Next action", onClick = {})
                }
            }
        }

        val previous = composeRule.onNodeWithText("Previous action")
        val retry = composeRule.onNodeWithText("Retry")
        val next = composeRule.onNodeWithText("Next action")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.setInTouchMode(false)
        try {
            // A preceding touch test can leave Compose in touch input mode even after
            // the Activity gets window focus. Enter keyboard mode with a real Tab.
            composeRule.waitUntil(5_000) { composeRule.activity.hasWindowFocus() }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            composeRule.waitUntil(5_000) { !composeRule.activity.window.decorView.isInTouchMode }
            previous.performSemanticsAction(SemanticsActions.RequestFocus)
            previous.assertIsFocused()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            retry.assertIsFocused()

            composeRule.runOnIdle { loading.value = false }
            composeRule.onNode(
                hasStateDescription("Empty").and(
                    SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                ),
            ).assertExists()
            composeRule.onNodeWithText("No samples").assertExists()
            retry.assertIsFocused()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            next.assertIsFocused()
        } finally {
            instrumentation.setInTouchMode(true)
        }
    }

    @Test
    fun pressedDestructiveButtonKeepsItsFillOpaque() {
        composeRule.setContent {
            NoopTheme(AppearanceMode.LIGHT) {
                NoopButton(text = "Remove sample", kind = NoopButtonKind.Destructive, onClick = {})
            }
        }

        val button = composeRule.onNodeWithText("Remove sample")
        val restingFill = button.captureToImage().toPixelMap().let {
            it[it.width / 8, it.height / 2].toArgb()
        }
        button.performTouchInput { down(center) }
        val pressedFill = button.captureToImage().toPixelMap().let {
            it[it.width / 8, it.height / 2].toArgb()
        }
        button.performTouchInput { up() }

        assertEquals(restingFill, pressedFill)
    }

    @Test
    fun longActionLabelWrapsAtEnlargedFontScale() {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.8f)) {
                NoopTheme {
                    DesignStateMessage(
                        kind = DesignMessageKind.Permission,
                        title = "Permission needed",
                        stateDescription = "Permission unavailable",
                        body = "Allow access in system settings to continue.",
                        actionLabel = "Open permission settings on this device",
                        onAction = {},
                        modifier = Modifier.width(280.dp),
                    )
                }
            }
        }

        composeRule.onNodeWithText("Permission needed", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Allow access in system settings to continue.", useUnmergedTree = true)
            .assertIsDisplayed()
        val actionLabel = composeRule.onNodeWithText(
            "Open permission settings on this device", useUnmergedTree = true,
        )
        actionLabel.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        actionLabel.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Long action should wrap", layouts.single().lineCount > 1)
        assertFalse("Long action should fit", layouts.single().hasVisualOverflow)
        composeRule.onNode(hasClickAction())
            .assertIsDisplayed()
            .assertHeightIsAtLeast(Metrics.minTouchTarget)
    }
}
