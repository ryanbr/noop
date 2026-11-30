package com.noop.protocol

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks event labels against the protocol catalogue in the JVM test resources.
 * Event labels are also consumed by the BLE layer, so missing names change behaviour.
 */
class EventCatalogueTest {

    /**
     * Locates the schema the same way [DecoderOracleTest.oracleCopiesAreIdentical] locates the Swift oracle
     * copy — `user.dir` is the module dir or the repo root depending on how the runner was launched — and
     * skips gracefully by the same convention if the Swift tree is not present.
     */
    @Test
    fun everyEventInTheProtocolCatalogueIsNamedOnAndroid() {
        val stream = requireNotNull(javaClass.getResourceAsStream("/whoop_protocol.json"))
        val catalogue = stream.bufferedReader().use { JSONObject(it.readText()) }
        val events = catalogue.getJSONObject("enums").getJSONObject("EventNumber")
        val schema = events.keys().asSequence().associate { it.toInt() to events.getString(it) }
        assertTrue("EventNumber block parsed empty", schema.isNotEmpty())

        val kotlin = EventNumber.entries.associate { it.rawValue to it.name }
        assertEquals("Android is missing events the schema names", emptySet<Int>(), schema.keys - kotlin.keys)
        assertEquals("Android names events the schema does not", emptySet<Int>(), kotlin.keys - schema.keys)
        for ((raw, name) in schema) {
            assertEquals("event $raw", name, kotlin[raw])
        }
    }

    /** A copy-paste renumber would otherwise shadow an event silently. */
    @Test
    fun rawValuesAreUnique() {
        assertEquals(
            EventNumber.entries.size,
            EventNumber.entries.map { it.rawValue }.toSet().size,
        )
    }

    /** The events from #791 that an Android reporter could not previously name. */
    @Test
    fun theEventsThatMatterForAndroidBugReportsAreNamed() {
        assertEquals("EXTENDED_BATTERY_INFORMATION", EventNumber.fromRaw(63)?.name)  // untested battery path
        assertEquals("RTC_LOST", EventNumber.fromRaw(13)?.name)                      // scrambled RTC
        assertEquals("SET_RTC", EventNumber.fromRaw(16)?.name)                       // SET_CLOCK not sticking
        assertEquals("BOOT", EventNumber.fromRaw(15)?.name)                          // brownout/reboot
        assertEquals("BOOT_REPORT", EventNumber.fromRaw(30)?.name)
        assertEquals("BLE_SYSTEM_RESET", EventNumber.fromRaw(43)?.name)
    }

    /**
     * The behavioural bug the missing names caused, not just the cosmetic one.
     *
     * `DroppedRtcEvent.isRtcStateKind` matches the event LABEL by prefix, and the label is built from this
     * enum (`"NAME(raw)"`, pinned by [FramingTest]). While events 13/15/16/30 were unnamed on Android their
     * labels were `0x0D(13)` and friends, which match nothing — so the #324 dropped-RTC diagnostic was dead
     * code on Android even though it mirrors Swift and iOS has captured it since #324
     * (`HistoricalTimestampGateTests` pins the very string asserted below). That is the diagnostic which
     * explains a future-dated strap, exactly the symptom reported in #791.
     */
    @Test
    fun rtcStateDiagnosticCanNowActuallyFire() {
        // The exact label the Swift twin's test asserts.
        assertTrue(DroppedRtcEvent.isRtcStateKind("RTC_LOST(13)"))
        assertTrue(DroppedRtcEvent.isRtcStateKind("BOOT(15)"))
        assertTrue(DroppedRtcEvent.isRtcStateKind("SET_RTC(16)"))
        assertTrue(DroppedRtcEvent.isRtcStateKind("BOOT_REPORT(30)"))

        // What Android produced before, and why the diagnostic never fired there.
        assertFalse(DroppedRtcEvent.isRtcStateKind("0x0D(13)"))
        // Still correctly excluded: not an RTC-state event.
        assertFalse(DroppedRtcEvent.isRtcStateKind("BATTERY_LEVEL(3)"))
        assertFalse(DroppedRtcEvent.isRtcStateKind("0x44(68)"))
    }

    /**
     * An unnamed number must stay unnamed. Event 68 (`0x44`) was observed on a real WHOOP 4.0 in #791 and is
     * unknown to both platforms; inventing a name — or borrowing one from `CommandNumber`, where 68 is a
     * different thing entirely — would put a fiction in the log, which is worse than a hex code.
     */
    @Test
    fun unknownEventsAreNotGivenInventedNames() {
        assertNull(EventNumber.fromRaw(68))
        assertNull(EventNumber.fromRaw(48))
        assertNull(EventNumber.fromRaw(123))
        assertNull(EventNumber.fromRaw(255))
    }
}
