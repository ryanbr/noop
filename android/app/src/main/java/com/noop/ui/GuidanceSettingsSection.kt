package com.noop.ui

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.alarm.SmartAlarmStore
import com.noop.alarm.WindDownStore
import com.noop.notif.EffectiveQuietHours
import com.noop.notif.FixedQuietHours
import com.noop.data.RecommendationSnapshot
import com.noop.notif.DailyGuidanceAlerts
import com.noop.notif.GoalProgressAlerts
import com.noop.notif.dailyNightToken
import com.noop.notif.GuidanceAndroidStatus
import com.noop.notif.GuidanceCategory
import com.noop.notif.GuidanceNotificationChannels
import com.noop.notif.GuidanceNotificationSettings
import com.noop.notif.QuietHoursMode
import com.noop.notif.QuietHoursSource
import com.noop.notif.descriptionRes
import com.noop.notif.plannedSleepSchedule
import com.noop.notif.titleRes
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone

@Composable
internal fun GuidanceSettingsSection(vm: AppViewModel) {
    val context = LocalContext.current
    val app = context.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember(app) { GuidanceNotificationSettings.from(app) }
    val channels = remember(context) { GuidanceNotificationChannels(context) }
    val alarm = remember(app) { SmartAlarmStore.from(app) }
    val windDown = remember(app) { WindDownStore.from(app) }
    val alarmEnabled by vm.phoneAlarmEnabled.collectAsStateWithLifecycle()
    val windDownEnabled by vm.windDownEnabled.collectAsStateWithLifecycle()
    val wakeMinute by vm.phoneAlarmTargetMinutes.collectAsStateWithLifecycle()
    val wakeDays by vm.phoneAlarmWeekdays.collectAsStateWithLifecycle()
    val phoneWindow by vm.phoneAlarmWindowMinutes.collectAsStateWithLifecycle()
    val overrides by vm.phoneAlarmDayOverrides.collectAsStateWithLifecycle()

    var optedIn by remember(prefs) { mutableStateOf(GuidanceCategory.entries.filter { prefs.optedInAt(it) != null }.toSet()) }
    var mode by remember(prefs) { mutableStateOf(prefs.mode) }
    var fixed by remember(prefs) { mutableStateOf(prefs.fixedHours) }
    var statuses by remember(channels) { mutableStateOf(GuidanceCategory.entries.associateWith(channels::status)) }
    var permissionRequested by remember(prefs) { mutableStateOf(prefs.requestedPermission) }
    var zone by remember { mutableStateOf(ZoneId.systemDefault()) }
    var now by remember { mutableStateOf(Instant.now()) }

    fun refreshClock() {
        zone = ZoneId.systemDefault()
        now = Instant.now()
    }

    fun refreshAndroidStatus() {
        statuses = GuidanceCategory.entries.associateWith(channels::status)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshAndroidStatus()
        DailyGuidanceAlerts.recheck(app)
    }

    fun requestPermission() {
        prefs.requestedPermission = true
        permissionRequested = true
        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    DisposableEffect(app, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                optedIn.forEach(channels::ensure)
                refreshAndroidStatus()
                refreshClock()
            }
        }
        lifecycle.addObserver(observer)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refreshClock()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            app.unregisterReceiver(receiver)
            lifecycle.removeObserver(observer)
        }
    }

    val sleep = remember(now, alarmEnabled, windDownEnabled, wakeMinute, wakeDays, overrides, phoneWindow) {
        plannedSleepSchedule(alarm, windDown)
    }
    val effective = remember(now, zone, mode, fixed, sleep) {
        prefs.quietHours(sleep).resolve(now, zone)
    }

    LaunchedEffect(now, zone, effective.recheckAt) {
        val midnight = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        val boundary = effective.recheckAt?.takeIf { it > now }?.let { minOf(it, midnight) } ?: midnight
        delay(Duration.between(Instant.now(), boundary).toMillis().coerceAtLeast(1L))
        refreshClock()
    }

    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(stringResource(R.string.guidance_notifications_phone), style = NoopType.title2, color = Palette.textPrimary)
            GuidanceCategory.entries.forEach { category ->
                val enabled = category in optedIn
                val status = statuses.getValue(category)
                val canAsk = status == GuidanceAndroidStatus.PermissionRequired &&
                    (!permissionRequested || context.activity()?.let {
                        ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.POST_NOTIFICATIONS)
                    } == true)
                GuidanceCategorySettings(
                    category = category,
                    enabled = enabled,
                    status = status,
                    canAsk = canAsk,
                    onToggle = { value ->
                        val baseline = if (value && category == GuidanceCategory.DailyGuidance) {
                            RecommendationSnapshot.read(app).map { dailyNightToken(it.sourceId, it.startedAt) }.toSet()
                        } else emptySet()
                        prefs.setOptedIn(category, value, Instant.now(), baseline)
                        if (category == GuidanceCategory.DailyGuidance) {
                            if (value) DailyGuidanceAlerts.recheck(app) else DailyGuidanceAlerts.cancel(app)
                        }
                        optedIn = if (value) optedIn + category else optedIn - category
                        if (value) {
                            channels.ensure(category)
                            if (canAsk && !permissionRequested) requestPermission()
                        }
                        refreshAndroidStatus()
                        if (category == GuidanceCategory.GoalProgress) {
                            if (!value) GoalProgressAlerts.cancelDisplayed(app)
                            GoalProgressAlerts.recheck(app)
                        }
                    },
                    onAndroidSettings = {
                        if (canAsk) requestPermission()
                        else context.startActivity(channels.settingsIntent(category, statuses.getValue(category)))
                    },
                )
            }
            Text(
                stringResource(
                    R.string.guidance_notifications_public_preview,
                    stringResource(R.string.guidance_notifications_public_title),
                ),
                style = NoopType.footnote,
                color = Palette.textSecondary,
            )
        }
    }
    GuidanceQuietHoursSettings(
        mode = mode,
        effective = effective,
        zone = zone,
        fixed = fixed,
        onMode = {
            prefs.mode = it
            mode = it
            GoalProgressAlerts.recheck(app)
            DailyGuidanceAlerts.recheck(app)
        },
        onFixed = {
            prefs.fixedHours = it
            fixed = it
            GoalProgressAlerts.recheck(app)
            DailyGuidanceAlerts.recheck(app)
        },
    )
}

@Composable
private fun GuidanceCategorySettings(
    category: GuidanceCategory,
    enabled: Boolean,
    status: GuidanceAndroidStatus,
    canAsk: Boolean,
    onToggle: (Boolean) -> Unit,
    onAndroidSettings: () -> Unit,
) {
    val title = stringResource(category.titleRes)
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = Metrics.minTouchTarget)
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Metrics.space12),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = NoopType.body, color = Palette.textPrimary)
                Text(stringResource(category.descriptionRes), style = NoopType.footnote, color = Palette.textSecondary)
            }
            Switch(
                checked = enabled,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Palette.surfaceBase,
                    checkedTrackColor = Palette.accent,
                    uncheckedThumbColor = Palette.textSecondary,
                    uncheckedTrackColor = Palette.surfaceInset,
                    uncheckedBorderColor = Palette.hairline,
                ),
            )
        }
        if (enabled) {
            val statusText = when (status) {
                GuidanceAndroidStatus.PermissionRequired -> R.string.guidance_notifications_android_permission
                GuidanceAndroidStatus.AppBlocked -> R.string.guidance_notifications_android_app_blocked
                GuidanceAndroidStatus.ChannelBlocked -> R.string.guidance_notifications_android_channel_blocked
                GuidanceAndroidStatus.Available -> null
            }
            if (statusText != null) {
                Text(stringResource(statusText), style = NoopType.footnote, color = Palette.textSecondary)
            }
            NoopButton(
                text = if (canAsk) stringResource(R.string.guidance_notifications_allow)
                else stringResource(R.string.guidance_notifications_android_settings, title),
                kind = NoopButtonKind.Secondary,
                onClick = onAndroidSettings,
            )
        }
    }
}

@Composable
private fun GuidanceQuietHoursSettings(
    mode: QuietHoursMode,
    effective: EffectiveQuietHours,
    zone: ZoneId,
    fixed: FixedQuietHours?,
    onMode: (QuietHoursMode) -> Unit,
    onFixed: (FixedQuietHours?) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val fixedLabel = stringResource(R.string.guidance_notifications_fixed)
    val followLabel = stringResource(R.string.guidance_notifications_follow)
    val title = stringResource(R.string.guidance_notifications_quiet_hours)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(title, style = NoopType.title2, color = Palette.textPrimary)
            SegmentedPillControl(
                items = QuietHoursMode.entries,
                selection = mode,
                label = { if (it == QuietHoursMode.Fixed) fixedLabel else followLabel },
                onSelect = onMode,
                adaptsToAvailableWidth = true,
                accessibilityLabel = title,
                controlHeight = Metrics.minTouchTarget,
            )
            EffectiveQuietHoursPreview(effective, mode, zone)
            if (editing) {
                FixedHoursEditor(
                    fixed = fixed,
                    onSave = {
                        onFixed(it)
                        editing = false
                    },
                    onCancel = { editing = false },
                )
            } else {
                NoopButton(
                    text = stringResource(if (fixed == null) R.string.guidance_notifications_set_fixed
                    else R.string.guidance_notifications_change_fixed),
                    kind = NoopButtonKind.Secondary,
                    onClick = { editing = true },
                )
            }
        }
    }
}

@Composable
private fun EffectiveQuietHoursPreview(effective: EffectiveQuietHours, mode: QuietHoursMode, zone: ZoneId) {
    val context = LocalContext.current
    val interval = effective.interval
    if (interval != null) {
        val format = when (effective.source) {
            QuietHoursSource.Planned -> R.string.guidance_notifications_planned_window
            else -> R.string.guidance_notifications_fixed_window
        }
        Text(
            stringResource(format, datedTime(context, interval.start, zone), datedTime(context, interval.end, zone)),
            style = NoopType.body,
            color = Palette.textPrimary,
        )
    }
    val statusText = when (effective.source) {
        QuietHoursSource.FixedFallback -> R.string.guidance_notifications_fallback
        QuietHoursSource.PlannedWithFixedFallback -> R.string.guidance_notifications_mixed_window
        QuietHoursSource.Paused -> if (mode == QuietHoursMode.Fixed) R.string.guidance_notifications_paused_fixed
        else R.string.guidance_notifications_paused_follow
        QuietHoursSource.Fixed, QuietHoursSource.Planned -> null
    }
    if (statusText != null) {
        Text(stringResource(statusText), style = NoopType.footnote, color = Palette.textSecondary)
    }
}

@Composable
private fun FixedHoursEditor(
    fixed: FixedQuietHours?,
    onSave: (FixedQuietHours?) -> Unit,
    onCancel: () -> Unit,
) {
    var start by rememberSaveable { mutableStateOf(fixed?.start?.toSecondOfDay()?.div(60) ?: 22 * 60 + 30) }
    var end by rememberSaveable { mutableStateOf(fixed?.end?.toSecondOfDay()?.div(60) ?: 6 * 60 + 45) }
    FixedHourPicker(start, R.string.guidance_notifications_start) { start = it }
    FixedHourPicker(end, R.string.guidance_notifications_end) { end = it }
    if (start == end) {
        Text(stringResource(R.string.guidance_notifications_distinct), style = NoopType.footnote, color = Palette.textSecondary)
    }
    NoopButton(
        text = stringResource(R.string.guidance_notifications_save),
        enabled = start != end,
        onClick = { onSave(FixedQuietHours(LocalTime.ofSecondOfDay(start * 60L), LocalTime.ofSecondOfDay(end * 60L))) },
    )
    if (fixed != null) {
        NoopButton(
            text = stringResource(R.string.guidance_notifications_clear_fixed),
            kind = NoopButtonKind.Tertiary,
            onClick = { onSave(null) },
        )
    }
    NoopButton(stringResource(R.string.guidance_notifications_cancel), kind = NoopButtonKind.Tertiary, onClick = onCancel)
}

@Composable
private fun FixedHourPicker(minutes: Int, label: Int, onPicked: (Int) -> Unit) {
    val context = LocalContext.current
    val display = DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(minutes * 60_000L))
    NoopButton(stringResource(label, display), kind = NoopButtonKind.Secondary) {
        TimePickerDialog(
            context,
            { _, hour, minute -> onPicked(hour * 60 + minute) },
            minutes / 60,
            minutes % 60,
            DateFormat.is24HourFormat(context),
        ).show()
    }
}

private fun datedTime(context: Context, instant: Instant, zone: ZoneId): String {
    val date = Date.from(instant)
    val tz = TimeZone.getTimeZone(zone.id)
    return listOf(DateFormat.getDateFormat(context), DateFormat.getTimeFormat(context))
        .joinToString(" ") { formatter -> formatter.apply { timeZone = tz }.format(date) }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
