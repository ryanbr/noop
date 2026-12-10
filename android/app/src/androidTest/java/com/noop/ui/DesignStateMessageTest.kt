package com.noop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
    val composeRule = createComposeRule()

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
