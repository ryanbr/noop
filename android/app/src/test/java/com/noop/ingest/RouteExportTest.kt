package com.noop.ingest

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.xmlpull.v1.XmlPullParser

/**
 * RouteExport (GPX/FIT) is validated by ROUND-TRIP through [ActivityFileImporter]: a route + metadata is
 * exported, then re-parsed, and the decoded track/summary must match. This pins the encoders against the
 * app's own decoders (the same decoders that read real Strava/Garmin files), so a byte-layout regression
 * in either format is caught off-device. The Swift twin (`RouteExporterTests`) asserts the same shape.
 */
class RouteExportTest {

    // The GPX path parses via ActivityFileImporter's pull-parser seam; android.util.Xml is a throwing
    // stub off-device, so swap in kXML2 exactly like ActivityFileImporterTest.
    @Before fun installRealParser() {
        ActivityFileImporter.newPullParser = {
            Class.forName("org.kxml2.io.KXmlParser").getDeclaredConstructor().newInstance() as XmlPullParser
        }
    }

    @After fun resetParser() { ActivityFileImporter.newPullParser = { android.util.Xml.newPullParser() } }

    private val route = listOf(
        RouteExport.Point(37.334900, -122.009000),
        RouteExport.Point(37.335200, -122.008400),
        RouteExport.Point(37.335900, -122.007700),
        RouteExport.Point(37.336500, -122.006900),
    )
    private val startTs = 1_723_000_000L
    private val endTs = 1_723_001_800L // +30 min

    @Test fun gpxRoundTripsThroughTheImporter() {
        val bytes = RouteExport.buildGpx(route, startTs, endTs, "running")
            .toByteArray(Charsets.UTF_8)
        assertEquals(ActivityFileImporter.Format.GPX, ActivityFileImporter.detectFormat(bytes))
        val a = ActivityFileImporter.parse(bytes, "route.gpx").activity
        assertNotNull(a)
        assertEquals(route.size, a!!.route.size)
        for (i in route.indices) {
            assertEquals(route[i].lat, a.route[i].lat, 1e-5)
            assertEquals(route[i].lon, a.route[i].lon, 1e-5)
        }
        // Interpolated per-point times span the whole window, so start/end round-trip exactly.
        assertEquals(startTs, a.startTs)
        assertEquals(endTs, a.endTs)
    }

    @Test fun fitRoundTripsThroughTheImporter() {
        val bytes = RouteExport.buildFit(
            route, startTs, endTs, "cycling",
            distanceM = 1234.5, energyKcal = 210.0, avgHr = 142, maxHr = 171,
        )
        assertEquals(ActivityFileImporter.Format.FIT, ActivityFileImporter.detectFormat(bytes))
        val a = ActivityFileImporter.parse(bytes, "route.fit").activity
        assertNotNull(a)
        assertEquals(route.size, a!!.route.size)
        for (i in route.indices) {
            assertEquals(route[i].lat, a.route[i].lat, 1e-5)
            assertEquals(route[i].lon, a.route[i].lon, 1e-5)
        }
        assertEquals("Cycling", a.sport)
        assertEquals(1234.5, a.distanceM!!, 0.5)
        assertEquals(210.0, a.energyKcal!!, 0.5)
        assertEquals(142, a.avgHr)
        assertEquals(171, a.maxHr)
        assertEquals(startTs, a.startTs)
        assertEquals(endTs, a.endTs)
    }

    @Test fun fitHasValidHeaderAndCrc() {
        val bytes = RouteExport.buildFit(route, startTs, endTs, "run")
        // 12-byte header, ".FIT" at offset 8, declared data size fits, trailing CRC matches.
        assertEquals(12, bytes[0].toInt() and 0xFF)
        assertEquals('.'.code, bytes[8].toInt() and 0xFF)
        assertEquals('F'.code, bytes[9].toInt() and 0xFF)
        val dataSize = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8) or
            ((bytes[6].toInt() and 0xFF) shl 16) or ((bytes[7].toInt() and 0xFF) shl 24)
        assertEquals(12 + dataSize + 2, bytes.size) // header + body + 2-byte CRC
        val crc = (bytes[bytes.size - 2].toInt() and 0xFF) or ((bytes[bytes.size - 1].toInt() and 0xFF) shl 8)
        assertEquals(RouteExport.fitCrc(bytes.copyOfRange(0, bytes.size - 2)), crc)
    }

    @Test fun fitSemicircleHalfTiesRoundAwayFromZeroOnBothPlatforms() {
        // One-point FIT layout: record data starts at byte 50, then local header (1), timestamp (4),
        // and signed little-endian latitude (4). Exercise exact negative half-ties plus positive controls.
        val semicirclesPerDegree = 2_147_483_648.0 / 180.0
        val targets = listOf(-1.5, -0.5, 0.5, 1.5)
        val expectedPositionBytes = listOf(
            listOf(0xfe, 0xff, 0xff, 0xff), listOf(0xff, 0xff, 0xff, 0xff),
            listOf(0x01, 0x00, 0x00, 0x00), listOf(0x02, 0x00, 0x00, 0x00),
        )
        val expectedCrcBytes = listOf(listOf(0xb6, 0xee), listOf(0xda, 0x25), listOf(0x1d, 0xf4), listOf(0xaa, 0xe9))
        val outputs = targets.map { target ->
            val bytes = RouteExport.buildFit(
                listOf(RouteExport.Point(target / semicirclesPerDegree, 0.0)),
                startTs, endTs, "run",
            )
            val raw = (bytes[55].toInt() and 0xFF) or ((bytes[56].toInt() and 0xFF) shl 8) or
                ((bytes[57].toInt() and 0xFF) shl 16) or (bytes[58].toInt() shl 24)
            Triple(raw, bytes.slice(55..58).map { it.toInt() and 0xFF }, bytes.takeLast(2).map { it.toInt() and 0xFF })
        }
        assertEquals(listOf(-2, -1, 1, 2), outputs.map { it.first })
        assertEquals(expectedPositionBytes, outputs.map { it.second })
        assertEquals(expectedCrcBytes, outputs.map { it.third })
    }

    @Test fun singlePointAndEmptyDegradeGracefully() {
        // One point: still a valid file, one trackpoint at startTs.
        val one = RouteExport.buildFit(listOf(route.first()), startTs, endTs, "walk")
        val a = ActivityFileImporter.parse(one, "x.fit").activity
        assertNotNull(a)
        assertEquals(1, a!!.route.size)
        // Empty GPX is still well-formed (no trackpoints); the importer rejects it without throwing.
        val gpx = RouteExport.buildGpx(emptyList(), startTs, endTs, "run").toByteArray(Charsets.UTF_8)
        assertTrue(String(gpx).contains("<trkseg>"))
    }

    @Test fun fitWithoutHrDoesNotFabricateHr() {
        // Regression: the FIT "no HR" case must decode to NULL HR. validHr accepts 1..300, so a 0xFF
        // sentinel would be misread as a real HR of 255 — the fields must be OMITTED, not sentinelled.
        val bytes = RouteExport.buildFit(route, startTs, endTs, "walk") // no HR, no calories
        val a = ActivityFileImporter.parse(bytes, "x.fit").activity
        assertNotNull(a)
        assertNull(a!!.avgHr)
        assertNull(a.maxHr)
        assertNull(a.energyKcal)
    }

    // MARK: - Per-point HR

    /** Samples straddling the 4-point route's interpolated times [start, +600, +1200, +1800]: one
     *  BEFORE the first point (never attributed backwards), one between points 1-2, one between points
     *  2-3 — hold-forward must produce [null, 120, 150, 150]. */
    private val hrSamples = listOf(
        ActivityFileImporter.HrPoint(startTs + 90, 120),
        ActivityFileImporter.HrPoint(startTs + 1_000, 150),
    )

    @Test fun alignHrHoldsForwardAndNeverReachesIntoTheFuture() {
        // Unsorted input: the result must not depend on query order.
        val shuffled = listOf(
            ActivityFileImporter.HrPoint(25, 200), ActivityFileImporter.HrPoint(5, 100),
        )
        assertEquals(
            listOf<Int?>(null, 100, 100, 200),
            RouteExport.alignHr(longArrayOf(0, 10, 20, 30), shuffled),
        )
        // Empty samples: every point unaligned — the no-HR path.
        assertEquals(
            listOf<Int?>(null, null),
            RouteExport.alignHr(longArrayOf(0, 10), emptyList()),
        )
    }

    @Test fun gpxCarriesPerPointHrAndRoundTrips() {
        val xml = RouteExport.buildGpx(route, startTs, endTs, "running", hrSamples)
        assertTrue(xml.contains("xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\""))
        // Exactly 3 points carry HR — the first (before the first sample) carries none.
        assertEquals(3, Regex("<gpxtpx:hr>").findAll(xml).count())
        val a = ActivityFileImporter.parse(xml.toByteArray(Charsets.UTF_8), "r.gpx").activity
        assertNotNull(a)
        assertEquals(route.size, a!!.route.size)
        assertEquals(3, a.hrSampleCount)
        assertEquals(listOf(120, 150, 150), a.hrSamples.map { it.bpm })
        assertEquals(listOf(startTs + 600, startTs + 1200, startTs + 1800), a.hrSamples.map { it.ts })
    }

    @Test fun fitCarriesPerPointHrAndRoundTrips() {
        val bytes = RouteExport.buildFit(route, startTs, endTs, "running", hrSamples = hrSamples)
        val a = ActivityFileImporter.parse(bytes, "r.fit").activity
        assertNotNull(a)
        assertEquals(route.size, a!!.route.size)
        // The leading gap is the FIT 0xFF invalid sentinel, which the decoder must reject rather than
        // read as 255 bpm (validHr accepts 1..300) — 3 samples, not 4.
        assertEquals(3, a.hrSampleCount)
        assertEquals(listOf(120, 150, 150), a.hrSamples.map { it.bpm })
        assertEquals(listOf(startTs + 600, startTs + 1200, startTs + 1800), a.hrSamples.map { it.ts })
        assertTrue(a.hrSamples.none { it.bpm == 255 })
    }

    @Test fun gpxWithHrMatchesTheSwiftOracleBytes() {
        // Oracle: Swift RouteExporter.buildGpx over this exact input (RouteExporterTests fixture),
        // its stdout pasted verbatim. If this twin's bytes drift, this test fails here, not in review.
        val expected = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="NOOP" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
  <metadata>
    <time>2024-08-07T03:06:40Z</time>
  </metadata>
  <trk>
    <name>Run</name>
    <type>run</type>
    <trkseg>
      <trkpt lat="37.334900" lon="-122.009000"><time>2024-08-07T03:06:40Z</time></trkpt>
      <trkpt lat="37.335200" lon="-122.008400"><time>2024-08-07T03:16:40Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>120</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions></trkpt>
      <trkpt lat="37.335900" lon="-122.007700"><time>2024-08-07T03:26:40Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>150</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions></trkpt>
      <trkpt lat="37.336500" lon="-122.006900"><time>2024-08-07T03:36:40Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>150</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions></trkpt>
    </trkseg>
  </trk>
</gpx>
"""
        assertEquals(expected, RouteExport.buildGpx(route, startTs, endTs, "running", hrSamples))
    }

    @Test fun fitWithHrMatchesTheSwiftOracleBytes() {
        // Oracle: Swift RouteExporter.buildFit over this exact input, its stdout pasted verbatim
        // (lowercase hex). The leading `ff` is the 0xFF invalid sentinel on the point before the
        // first HR sample; 78/96/96 are 120/150/150 bpm.
        val expectedHex =
            "0c205c08bb0000002e4649544000000000030001000102840404860004ff00c0981541410000140004" +
            "fd048600048501048503010201c0981541739c8c1a7bf03ca9ff01189b15416eaa8c1a710c3da97801" +
            "709d15410dcb8c1a112d3da99601c89f154104e78c1a59523da996420000130004fd04860204" +
            "8607048609048602c89f1541c098154140771b00ffffffff430000120004fd04860204860704" +
            "8605010003c89f1541c098154140771b0001440000220003fd048601028402010004c89f1541" +
            "010000a208"
        val expected = expectedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(expected, RouteExport.buildFit(route, startTs, endTs, "running", hrSamples = hrSamples))
    }

    @Test fun interpolatedTimesSpanTheWindow() {
        val t = RouteExport.interpolatedTimes(5, 1000L, 2000L)
        assertEquals(1000L, t.first())
        assertEquals(2000L, t.last())
        assertEquals(1500L, t[2]) // midpoint
        assertTrue((1 until t.size).all { t[it] >= t[it - 1] })
        assertEquals(longArrayOf(500L).toList(), RouteExport.interpolatedTimes(1, 500L, 900L).toList())
    }

    @Test fun canonicalSportCollapsesAliases() {
        assertEquals("run", RouteExport.canonicalSport("Running"))
        assertEquals("cycle", RouteExport.canonicalSport("bike"))
        assertEquals("walk", RouteExport.canonicalSport("Walking"))
        assertEquals("hike", RouteExport.canonicalSport("hiking"))
        assertEquals("other", RouteExport.canonicalSport(null))
    }
}
