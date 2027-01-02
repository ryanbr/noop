package com.noop.ble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.noop.ui.NoopPrefs

/** Brings the background connection back after a phone restart or an app update, which both end the
 *  process. The launch reconnect (#67) needs the app to be opened; this does not. */
class BackgroundReconnectReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                val resume = shouldResumeConnection(
                    keepConnected = NoopPrefs.backgroundConnection(context),
                    hasSavedStrap = NoopPrefs.lastDevice(context) != null,
                    disconnectedByUser = NoopPrefs.disconnectedByUser(context),
                )
                if (resume) WhoopConnectionService.resume(context)
            }
        }
    }
}

internal fun shouldResumeConnection(
    keepConnected: Boolean,
    hasSavedStrap: Boolean,
    disconnectedByUser: Boolean,
): Boolean = keepConnected && hasSavedStrap && !disconnectedByUser

/** Push the persisted BLE-behaviour prefs to the client. The #477 Power-saving levers: the
 *  offload-cadence stretch uses the battery-% threshold (0 = off when the master is off); the HRV pause
 *  is its own Battery-Saver toggle. The riskier connection-priority idle throttle is deliberately NOT
 *  exposed here — it stays dormant pending on-strap validation (#478). Also pushes the independent
 *  #533 "Faster history sync" experiment (its own toggle, NOT gated on the Power-saving master: it is a
 *  sync-speed lever, not a power-saving one). */
internal fun applyPowerSavingPrefs(context: Context, ble: WhoopBleClient) {
    val on = NoopPrefs.powerSaving(context)
    // #533: the SAFE half of #477's connection-priority management shipped fully implemented but
    // DORMANT — nothing ever called this, so refreshConnectionPriority early-returned and EVERY
    // historical offload ran at the stack default. Behind the experimental toggle it escalates to HIGH
    // for the bounded offload burst (faster backlog drain). The RISKY idle→LOW_POWER half stays at 0
    // (still dormant, #478), and live-HR does not escalate (see WhoopBleClient.escalateForLiveHr) —
    // realtimeArmed covers the overnight capture window, which would otherwise hold HIGH for hours.
    // #477/#1005: the RISKY idle->LOW_POWER half was hard-coded to 0 here, so it was dormant for
    // everyone and its own validation plan could never run. Reads the pref now; still 0 by default,
    // so this changes nothing for anyone who has not deliberately set it.
    ble.setConnectionPriorityManagement(
        enabled = NoopPrefs.fastHistorySync(context),
        idleThrottleBatteryPct = NoopPrefs.idleThrottleBatteryPct(context),
    )
    // #533: the second, orthogonal sync-speed lever — prefer LE 2M around the offload burst. Also
    // independent of the Power-saving master, and its own toggle so a field report can tell the two
    // apart (they have opposite battery profiles). No-op unless on.
    ble.setFastLinkPhy(NoopPrefs.fastLinkPhy(context))
    // Low refresh is a sub-option too: only in effect while the master is on. Unlike the levers
    // around it, it is NOT battery-gated once chosen — it moves the BASE cadence to hourly.
    ble.setLowRefreshMode(on && NoopPrefs.lowRefresh(context))
    ble.setLowBatteryOffloadThrottle(if (on) NoopPrefs.powerSavingBatteryPct(context) else 0)
    // HRV pause is a sub-option: only effective while the master is on (defaults on when it is), and
    // now battery-%-aware like the offload lever — pass the same threshold.
    ble.setPauseCaptureOnPowerSave(
        on && NoopPrefs.pauseHrvOnPowerSave(context),
        NoopPrefs.powerSavingBatteryPct(context),
    )
}
