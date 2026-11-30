package com.noop.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks that the shared breakdown and timeline list sleep stages in chart-depth order
 * (awake, REM, light, deep), the convention used by the hypnogram (#2534).
 */
class SleepStageRowOrderTest {

    /** Chart depth, top to bottom. */
    private val expected = listOf("awake", "rem", "light", "deep")

    private fun repoRoot(): File {
        val userDir = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(userDir, File(userDir, ".."), File(userDir, "../.."))
        return candidates.firstOrNull { File(it, "android/app/src/main/java/com/noop/ui/SleepScreen.kt").isFile }
            ?: error("could not locate the repo root from ${userDir.absolutePath}")
    }

    private fun source(path: String): String = File(repoRoot(), path).readText()

    /** The stage names in the order [callSite] mentions them, from the call's own argument. */
    private fun order(src: String, callSite: String, marker: String): List<String> {
        val start = src.indexOf(callSite)
        assertTrue("missing call site: $callSite", start >= 0)
        val end = src.indexOf("\n    }", start)
        assertTrue("unterminated: $callSite", end > start)
        return Regex(marker).findAll(src.substring(start, end)).map { it.groupValues[1].lowercase() }.toList()
    }

    /** Android routes every surface through these two, so pinning them covers all of its screens. */
    @Test
    fun `android shared composables list their stages in chart-depth order`() {
        val breakdown = source("android/app/src/main/java/com/noop/ui/SleepStageBreakdownUi.kt")
        assertEquals("StageBreakdownRows", expected,
                     order(breakdown, "internal fun StageBreakdownRows", """StageBreakdownRow\("(\w+)""""))

        val screen = source("android/app/src/main/java/com/noop/ui/SleepScreen.kt")
        val start = screen.indexOf("internal fun StageTimeline(")
        assertTrue("missing StageTimeline", start >= 0)
        val listStart = screen.indexOf("listOf(", start)
        val listEnd = screen.indexOf(").forEach", listStart)
        assertTrue("unterminated stage list", listEnd > listStart)
        val found = Regex("""Triple\("(\w+)"""").findAll(screen.substring(listStart, listEnd))
            .map { it.groupValues[1].lowercase() }.toList()
        assertEquals("StageTimeline", expected, found)
    }

}
