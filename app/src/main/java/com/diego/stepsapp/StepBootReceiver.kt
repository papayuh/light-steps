package com.diego.stepsapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restarts the counting service after a reboot or an app update (installing
 * kills the process, and nothing else would restart it). It does not mark the counter
 * reset: BOOT_COMPLETED also reaches a force-stopped app when it is next
 * launched, so [StepStore] detects reboots from the boot count instead.
 * BOOT_COMPLETED is on the platform's foreground-service-start allowlist;
 * starting a health-type FGS still requires ACTIVITY_RECOGNITION, which we
 * re-check.
 */
class StepBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        startStepService(context)
    }
}
