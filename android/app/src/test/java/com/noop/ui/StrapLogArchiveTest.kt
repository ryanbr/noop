package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Checks on-disk strap log retention, deferred writes and the diagnostic export format. */
class StrapLogArchiveTest {

    @get:Rule val folder = TemporaryFolder()

    private val t0Ms = 1_790_000_000_000L

    private fun process(dir: File, seconds: Long, budget: Long = StrapLogArchive.BUDGET_BYTES,
                        segment: Long = StrapLogArchive.SEGMENT_BYTES) =
        StrapLogArchive(dir, budget, segment, t0Ms + seconds * 1000)

    private fun iso(seconds: Long) = Instant.ofEpochSecond(t0Ms / 1000 + seconds).toString()

    @Test
    fun pruningDropsTheOldestSegmentsAndMarksTheClippedRun() {
        val dir = folder.newFolder()
        val oldest = File(dir, StrapLogArchive.fileName(t0Ms, 0)).apply { writeText("old run\n") }
        val priorStart = t0Ms + 100_000
        val clipped = File(dir, StrapLogArchive.fileName(priorStart, 0)).apply { writeText("old segment\n") }
        val kept = File(dir, StrapLogArchive.fileName(priorStart, 1)).apply { writeText("kept segment\n") }

        val current = process(dir, 200, budget = 22, segment = 100)
        current.append("current")

        assertFalse("the older run is removed first", oldest.exists())
        assertFalse("the next run's oldest segment is also outside the budget", clipped.exists())
        assertTrue("the newer segment still fits", kept.exists())
        assertEquals(
            "===== previous app session, 1 line(s), head clipped, rolled at ${iso(200)} (this launch) =====\n" +
                "kept segment\n===== current app session =====\ncurrent",
            current.exportText(),
        )
    }

    /** Before the first unlock after a boot the files are refused, and that is when a restart after a reboot is
     *  logged. Those lines stay in memory past a segment boundary (#2386 review: they used to vanish there) and
     *  reach disk the moment a file opens, so a later restart keeps them too. */
    @Test
    fun linesThatCannotBeWrittenWaitAndReachDiskOnceStorageOpens() {
        // A regular file blocks directory creation on any host. Removing it allows the next retry.
        val path = folder.newFile("strap-log")
        val locked = process(path, 0, segment = 200)
        val early = (1..100).map { String.format(java.util.Locale.US, "locked %03d", it) }
        early.forEach(locked::append)
        assertTrue("the blocked path is still a file", path.isFile)
        assertEquals(early.joinToString("\n"), locked.exportText())

        assertTrue("storage becomes available", path.delete())
        val later = (1..64).map { String.format(java.util.Locale.US, "unlocked %02d", it) }
        later.forEach(locked::append)
        assertEquals((early + later).joinToString("\n"), locked.exportText())
        assertEquals(
            "===== previous app session, 164 line(s), rolled at ${iso(10)} (this launch) =====\n" +
                (early + later).joinToString("\n") + "\n===== current app session =====\n",
            process(path, 10, segment = 200).exportText(),
        )
    }

    /** The pending buffer retains the newest lines within budget and reports a clipped head on disk. */
    @Test
    fun anUnwrittenBacklogStaysWithinTheBudgetAndSaysItsHeadWasClipped() {
        val path = folder.newFile("strap-log")
        val locked = process(path, 0, budget = 1_000, segment = 200)
        for (i in 1..200) locked.append(String.format(java.util.Locale.US, "locked %03d", i))
        val held = locked.exportText()
        assertTrue(held.toByteArray(Charsets.UTF_8).size <= 1_000)
        assertTrue("the newest line is kept", held.endsWith("locked 200"))
        assertFalse("the oldest line is the first to go", held.contains("locked 001"))

        assertTrue("storage becomes available", path.delete())
        for (i in 1..64) locked.append(String.format(java.util.Locale.US, "open %02d", i))
        assertTrue(process(path, 10, budget = 1_000, segment = 200).exportText().contains("head clipped"))
    }

    /** THE ONE THAT MATTERS: every line reaches disk as it is logged, so a process killed without warning (it is
     *  never closed here) leaves all of them for the next run's export — none held back for a batch. */
    @Test
    fun everyLineSurvivesARestartWithoutAClose() {
        val dir = folder.newFolder()
        val killed = process(dir, 0)
        listOf("20:34:01 double-tap", "20:34:02 buzz", "20:34:03 cpu").forEach(killed::append)

        val next = process(dir, 10)
        assertEquals(
            "===== previous app session, 3 line(s), rolled at ${iso(10)} (this launch) =====\n" +
                "20:34:01 double-tap\n20:34:02 buzz\n20:34:03 cpu\n===== current app session =====\n",
            next.exportText())
        next.append("20:34:12 restored")
        assertTrue(next.exportText().endsWith("===== current app session =====\n20:34:12 restored"))
    }

    /** A long run is split across files and exported whole, in order, even with an export in the middle. */
    @Test
    fun aLongRunIsSplitIntoSegmentsAndExportedWhole() {
        val dir = folder.newFolder()
        val archive = process(dir, 0, segment = 200)
        val lines = (1..100).map { String.format(java.util.Locale.US, "line %03d", it) }
        lines.forEachIndexed { i, line ->
            archive.append(line)
            if (i == 40) archive.exportText()
        }
        assertTrue("the run spans several segments", dir.listFiles()!!.size > 1)
        assertEquals(lines.joinToString("\n"), archive.exportText())
        assertEquals(lines, archive.exportLines())
    }

    /** Report tapped right after a restart, before the new process has logged a line, carries the run before it
     *  (#1263) — and the line form keeps the marker as its last line. */
    @Test
    fun anExportBeforeTheFirstLineCarriesTheRunBefore() {
        val dir = folder.newFolder()
        process(dir, 0).append("03:14 reconnect storm")
        val next = process(dir, 60)
        assertTrue(next.exportText().contains("03:14 reconnect storm"))
        assertTrue(next.exportText().endsWith("===== current app session =====\n"))
        assertEquals(StrapLogArchive.CURRENT_RUN_MARKER, next.exportLines().last())
    }

    @Test
    fun nothingLoggedExportsNothing() {
        assertEquals("", process(folder.newFolder(), 0).exportText())
    }

    /** The ring is carried over once: a second import never writes over it. */
    @Test
    fun theRingIsCarriedOverOnce() {
        val dir = folder.newFolder()
        process(dir, 0).importLegacy(listOf("ring line"))
        process(dir, 10).importLegacy(listOf("must not be written twice"))
        val text = process(dir, 20).exportText()
        assertTrue(text.startsWith("ring line\n"))
        assertFalse(text.contains("must not be written twice"))
    }
}
