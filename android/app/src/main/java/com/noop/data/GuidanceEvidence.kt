package com.noop.data

import android.content.Context
import com.noop.analytics.recommendation.DailyRecommendations
import com.noop.analytics.recommendation.DailyRecommendations.Night
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal data class GuidanceEvidence(
    val nights: List<Night>,
    val acceptedAt: Instant?,
    val hasSourceEvidence: Boolean = nights.isNotEmpty(),
    val dailyDeliveryAllowed: Boolean = false,
) {
    fun eligibleAcceptance(optedIn: Instant, now: Instant): Instant? =
        acceptedAt?.takeIf { dailyDeliveryAllowed && it > optedIn && it <= now }

    fun evaluate(now: Instant, zone: ZoneId, day: LocalDate): DailyRecommendations.Result =
        DailyRecommendations.evaluate(now, zone, day, nights)
}

/** The same source and intact-session checks serve Today and the background worker. */
internal fun guidanceEvidence(context: Context, repo: WhoopRepository, source: String) = flow {
    val document = RecommendationSnapshot.document(context)
    val sources = repo.importedSourceIds(source)
    val nights = document.nights.filter { it.sourceId in sources }
    if (nights.isEmpty()) {
        emit(GuidanceEvidence(emptyList(), document.acceptedAt))
        return@flow
    }
    repo.observeRecommendationSessions(
        nights.first().sourceId,
        nights.minOf { it.startedAt.epochSecond },
        nights.maxOf { it.startedAt.epochSecond },
    ).collect { sessions ->
        emit(GuidanceEvidence(
            intactGuidanceNights(nights, sessions), document.acceptedAt,
            hasSourceEvidence = true, dailyDeliveryAllowed = document.dailyDeliveryAllowed,
        ))
    }
}.flowOn(Dispatchers.IO)

internal fun intactGuidanceNights(nights: List<Night>, sessions: List<SleepSession>): List<Night> {
    val byStart = sessions.associateBy { it.startTs }
    return nights.filter { night ->
        val stored = byStart[night.startedAt.epochSecond]
        stored != null && stored.deviceId == night.sourceId && !stored.userEdited && stored.startTsAdjusted == null &&
            stored.endTs == night.endedAt.epochSecond
    }
}
