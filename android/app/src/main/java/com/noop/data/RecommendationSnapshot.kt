package com.noop.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.noop.analytics.recommendation.DailyRecommendations.Night
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Device-private evidence that can be rebuilt from a WHOOP export. */
internal object RecommendationSnapshot {
    private const val FORMAT = 1
    private const val MAX_NIGHTS = 31
    private val mutation = Mutex()
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    private var readable = true

    suspend fun <T> withMutation(block: suspend () -> T): T = mutation.withLock { block() }

    private fun file(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "daily-recommendation-evidence.json"))

    @Synchronized
    fun replace(context: Context, nights: List<Night>, expectedRevision: Long? = null) {
        if (expectedRevision != null && expectedRevision != changes.value) return
        val file = file(context)
        val rows = JSONArray()
        nights.sortedBy { it.wakeDay }.takeLast(MAX_NIGHTS).forEach { night ->
            rows.put(JSONObject().apply {
                put("source", night.sourceId)
                put("day", night.wakeDay.toString())
                put("start", night.startedAt.epochSecond)
                put("end", night.endedAt.epochSecond)
                put("asleep", night.asleepMinutes)
                put("need", night.needMinutes)
                put("hrv", night.hrv)
                put("rhr", night.restingHr)
            })
        }
        try {
            val stream = file.startWrite()
            try {
                stream.write(JSONObject().put("format", FORMAT).put("nights", rows)
                    .put("acceptedAt", System.currentTimeMillis())
                    .put("dailyDeliveryAllowed", com.noop.notif.DailyGuidanceAlerts.allowedAtAcceptance(context))
                    .toString().toByteArray())
                file.finishWrite(stream)
                readable = true
            } catch (error: IOException) {
                file.failWrite(stream)
                throw error
            }
        } catch (error: IOException) {
            readable = false
            file.delete()
            Log.w("RecommendationSnapshot", "Could not update local recommendation evidence", error)
        } finally {
            changes.value++
        }
        if (readable) com.noop.notif.DailyGuidanceAlerts.recheck(context)
    }

    @Synchronized
    fun clear(context: Context, expectedRevision: Long? = null): Long? {
        if (expectedRevision != null && expectedRevision != changes.value) return null
        val file = file(context)
        file.delete()
        readable = !file.baseFile.exists()
        changes.value++
        return changes.value
    }
    @Synchronized
    fun read(context: Context): List<Night> = document(context).nights

    data class Document(
        val nights: List<Night>,
        val acceptedAt: Instant? = null,
        val dailyDeliveryAllowed: Boolean = false,
    )

    @Synchronized
    fun document(context: Context): Document {
        if (!readable) return Document(emptyList())
        return runCatching {
            val document = JSONObject(file(context).readFully().decodeToString())
            if (document.getInt("format") != FORMAT) return Document(emptyList())
            val rows = document.getJSONArray("nights")
            require(rows.length() <= MAX_NIGHTS)
            val nights = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                Night(
                    sourceId = row.getString("source"),
                    wakeDay = LocalDate.parse(row.getString("day")),
                    startedAt = Instant.ofEpochSecond(row.getLong("start")),
                    endedAt = Instant.ofEpochSecond(row.getLong("end")),
                    asleepMinutes = row.optDouble("asleep").takeIf(Double::isFinite),
                    needMinutes = row.optDouble("need").takeIf(Double::isFinite),
                    hrv = row.optDouble("hrv").takeIf(Double::isFinite),
                    restingHr = row.optInt("rhr").takeIf { it > 0 },
                )
            }
            Document(
                nights,
                document.optLong("acceptedAt", -1).takeIf { it >= 0 }?.let(Instant::ofEpochMilli),
                document.optBoolean("dailyDeliveryAllowed", false),
            )
        }.getOrDefault(Document(emptyList()))
    }
}
