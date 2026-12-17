package com.noop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.noop.ingest.HealthConnectImporter
import kotlinx.coroutines.CancellationException

internal fun healthConnectMetricPermission(metric: MetricId?): String? = when (metric) {
    MetricId.Hrv -> HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
    MetricId.RestingHr -> HealthPermission.getReadPermission(RestingHeartRateRecord::class)
    MetricId.RespiratoryRate -> HealthPermission.getReadPermission(RespiratoryRateRecord::class)
    MetricId.Spo2 -> HealthPermission.getReadPermission(OxygenSaturationRecord::class)
    MetricId.Steps -> HealthPermission.getReadPermission(StepsRecord::class)
    MetricId.ActiveEnergy -> HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class)
    else -> null
}

internal fun metricSourceAccessUnavailable(
    permission: String?,
    selected: Set<String>,
    asked: Set<String>,
    granted: Set<String>?,
): Boolean = permission != null && permission in selected && permission in asked &&
    granted != null && permission !in granted

@Composable
internal fun rememberHealthConnectMetricAccessUnavailable(metric: MetricId?): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permission = remember(metric) { healthConnectMetricPermission(metric) }
    var unavailable by remember(permission, lifecycle) { mutableStateOf(false) }
    LaunchedEffect(permission, lifecycle) {
        if (permission == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            unavailable = false
            try {
                if (HealthConnectImporter.sdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return@repeatOnLifecycle
                val selected = HealthConnectImporter.permissionsFor(HealthConnectImporter.selectedCategories(context))
                val asked = HealthConnectImporter.askedPermissions(context)
                if (permission in selected && permission in asked) {
                    val granted = HealthConnectImporter.client(context).permissionController.getGrantedPermissions()
                    unavailable = metricSourceAccessUnavailable(permission, selected, asked, granted)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                unavailable = false
            }
        }
    }
    return unavailable
}
