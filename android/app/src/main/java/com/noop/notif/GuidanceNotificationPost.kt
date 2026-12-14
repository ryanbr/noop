package com.noop.notif

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.noop.R
import com.noop.ui.AppLanguagePrefs
import java.time.Duration
import java.time.Instant

internal fun postGuidanceNotification(
    context: Context,
    category: GuidanceCategory,
    tag: String,
    id: Int,
    title: Int,
    body: Int,
    intent: Intent,
    expiresAt: Instant,
) {
    val remaining = Duration.between(Instant.now(), expiresAt).toMillis()
    if (remaining <= 0) return
    val localized = AppLanguagePrefs.wrap(context)
    val tap = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    val public = NotificationCompat.Builder(context, category.channelId)
        .setSmallIcon(R.drawable.ic_stat_heart)
        .setContentTitle(localized.getString(R.string.guidance_notifications_public_title))
        .build()
    val notification = NotificationCompat.Builder(context, category.channelId)
        .setSmallIcon(R.drawable.ic_stat_heart)
        .setContentTitle(localized.getString(title))
        .setContentText(localized.getString(body))
        .setContentIntent(tap)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(public)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
        .setTimeoutAfter(remaining)
        .build()
    context.getSystemService(NotificationManager::class.java)?.notify(tag, id, notification)
}