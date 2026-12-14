package com.noop.notif

import android.content.Context
import android.content.Intent
import com.noop.analytics.recommendation.DailyRecommendations.Night
import com.noop.analytics.recommendation.DailyRecommendations.Result
import com.noop.data.GuidanceEvidence
import com.noop.data.SleepSession
import com.noop.data.intactGuidanceNights
import com.noop.ui.MainActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyGuidanceDeliveryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-14T09:00:00Z")
    private val day = LocalDate.of(2026, 12, 14)
    private val night = Night("my-whoop", day, now.minusSeconds(28_800), now.minusSeconds(3_600), 390.0, 480.0, null, null)
    private val session = SleepSession(night.sourceId, night.startedAt.epochSecond, night.endedAt.epochSecond)

    @Test fun onlyIntactEvidenceCanProduceACurrentRecommendation() {
        for (invalid in listOf(
            emptyList(), listOf(session.copy(userEdited = true)),
            listOf(session.copy(startTsAdjusted = session.startTs + 1)),
            listOf(session.copy(endTs = session.endTs + 1)),
        )) {
            val evidence = GuidanceEvidence(intactGuidanceNights(listOf(night), invalid), now)
            assertEquals(Result.Insufficient, evidence.evaluate(now, zone, day))
        }
        val intact = GuidanceEvidence(intactGuidanceNights(listOf(night), listOf(session)), now)
        val result = intact.evaluate(now, zone, day)
        assertTrue(result is Result.SleepOpportunity)
        assertNotNull(dailyGuidanceEvent(result, now, now, zone))
        assertNull(dailyGuidanceEvent(result, now, now.plusSeconds(86_400), zone))
    }

    @Test fun blockedAcceptanceStaysIneligibleAfterPermissionRecovery() {
        val enrollment = now.minusSeconds(60)
        val blocked = GuidanceEvidence(listOf(night), now, dailyDeliveryAllowed = false)
        assertNull(blocked.eligibleAcceptance(enrollment, now.plusSeconds(5)))
        val later = blocked.copy(acceptedAt = now.plusSeconds(1), dailyDeliveryAllowed = true)
        assertEquals(now.plusSeconds(1), later.eligibleAcceptance(enrollment, now.plusSeconds(5)))
        assertNull(later.eligibleAcceptance(now.plusSeconds(2), now.plusSeconds(5)))
    }

    @Test fun aDurableClaimBlocksTheSameDateAndTheSameNightAcrossZones() {
        val prefs = app.getSharedPreferences("daily-test", Context.MODE_PRIVATE)
        val journal = DailyGuidanceJournal(prefs)
        val originalDate = GuidanceEventKey.Day(day)
        val nightKey = GuidanceEventKey.Night(night.sourceId, night.startedAt)
        assertTrue(journal.reserve(originalDate, nightKey))
        val reopened = DailyGuidanceJournal(prefs)
        assertFalse(reopened.reserve(originalDate, nightKey.copy(start = nightKey.start.plusSeconds(1))))
        assertFalse(reopened.reserve(GuidanceEventKey.Day(day.plusDays(1)), nightKey))
        assertTrue(reopened.reserve(GuidanceEventKey.Day(day.plusDays(1)), nightKey.copy(start = nightKey.start.plusSeconds(86_400))))
    }

    @Test fun optInBaselineAndIntentAreCategorySpecific() {
        val settings = GuidanceNotificationSettings.from(app)
        val key = GuidanceEventKey.Night(night.sourceId, night.startedAt)
        settings.setOptedIn(GuidanceCategory.DailyGuidance, true, now, setOf(dailyNightToken(night.sourceId, night.startedAt)))
        assertTrue(settings.isDailyBaselineNight(key))
        assertNull(settings.optedInAt(GuidanceCategory.GoalProgress))
        val intent = DailyGuidanceAlerts.tapIntent(app)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertTrue(DailyGuidanceAlerts.isTap(intent))
        assertFalse(DailyGuidanceAlerts.isTap(Intent(intent).setAction(Intent.ACTION_MAIN)))
    }
}