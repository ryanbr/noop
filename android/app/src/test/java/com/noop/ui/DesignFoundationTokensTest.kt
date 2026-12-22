package com.noop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DesignFoundationTokensTest {
    @Test
    fun `dark and light themes retain mint accent and distinct surfaces`() {
        assertEquals(Color(0xFF27B09A), DarkTokens.accent)
        assertEquals(Color(0xFF149A78), LightTokens.accent)
        assertNotEquals(DarkTokens.surfaceBase, LightTokens.surfaceBase)
        assertNotEquals(DarkTokens.textPrimary, LightTokens.textPrimary)
    }

    @Test
    fun `semantic foregrounds meet readable contrast in both palettes`() {
        assertContrastAtLeast(DarkTokens.statusCriticalText, DarkTokens.statusCritical, 4.5f)
        assertContrastAtLeast(LightTokens.statusCriticalText, LightTokens.statusCritical, 4.5f)

        val context = RuntimeEnvironment.getApplication()
        val originalTokens = Palette.active
        val originalAccent = AccentPrefs.color
        val originalHex = AccentPrefs.customHex
        try {
            for (tokens in listOf(DarkTokens, LightTokens)) {
                Palette.active = tokens
                for (accent in AccentColor.entries) {
                    AccentPrefs.setColor(context, accent)
                    assertContrastAtLeast(Palette.textOnAccent, Palette.accent, 4.5f)
                    assertContrastAtLeast(Palette.accentTextOnRaised, tokens.surfaceRaised, 4.5f)
                    assertContrastAtLeast(Palette.accentTextOnRaised, tokens.surfaceBase, 4.5f)
                }
                AccentPrefs.setCustomHex(context, "#0000FF")
                AccentPrefs.setColor(context, AccentColor.CUSTOM)
                assertContrastAtLeast(Palette.textOnAccent, Palette.accent, 4.5f)
                assertContrastAtLeast(Palette.accentTextOnRaised, tokens.surfaceRaised, 4.5f)
                assertContrastAtLeast(Palette.accentTextOnRaised, tokens.surfaceBase, 4.5f)
            }
        } finally {
            AccentPrefs.setColor(context, originalAccent)
            AccentPrefs.setCustomHex(context, originalHex)
            Palette.active = originalTokens
        }
    }

    @Test
    fun `interactive target and spacing remain tokenized`() {
        assertEquals(48.dp, Metrics.minTouchTarget)
        assertEquals(4.dp, Metrics.space4)
        assertEquals(8.dp, Metrics.space8)
        assertEquals(16.dp, Metrics.space16)
        assertEquals(24.dp, Metrics.space24)
    }

    @Test
    fun `appearance preference retains System Light and Dark values`() {
        val context = RuntimeEnvironment.getApplication()
        for (mode in AppearanceMode.entries) {
            AppearancePrefs.set(context, mode)
            AppearancePrefs.load(context)
            assertEquals(mode, AppearancePrefs.mode)
        }
        AppearancePrefs.set(context, AppearanceMode.SYSTEM)
    }

    @Test
    fun `metric numeric typography keeps tabular figures`() {
        assertEquals("tnum", NoopType.number(24f).fontFeatureSettings)
        assertEquals("tnum", NoopType.tileValue.fontFeatureSettings)
    }

    private fun assertContrastAtLeast(foreground: Color, background: Color, minimum: Float) {
        fun luminance(color: Color): Double {
            fun linear(channel: Float): Double {
                val value = channel.toDouble()
                return if (value <= 0.04045) value / 12.92
                else Math.pow((value + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * linear(color.red) + 0.7152 * linear(color.green) + 0.0722 * linear(color.blue)
        }
        val first = luminance(foreground)
        val second = luminance(background)
        val ratio = (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
        assertTrue("contrast $foreground on $background was $ratio", ratio >= minimum)
    }
}
