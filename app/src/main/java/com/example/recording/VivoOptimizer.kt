package com.example.recording

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class DeviceTelemetry(
    val manufacturer: String = Build.MANUFACTURER,
    val model: String = Build.MODEL,
    val androidVersion: String = Build.VERSION.RELEASE ?: "${Build.VERSION.SDK_INT}",
    val sdkInt: Int = Build.VERSION.SDK_INT,
    val isVivoDevice: Boolean = Build.MANUFACTURER.equals("vivo", ignoreCase = true) ||
        Build.BRAND.equals("iqoo", ignoreCase = true),
    val availableRamMb: Long = 0L,
    val totalRamMb: Long = 0L,
    val batteryPercent: Int = 100,
    val batteryTempC: Float = 0f,
    val isCharging: Boolean = false,
    val thermalStatusLabel: String = "Nominal",
    val isThermallyThrottled: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false
) {
    val recommendedVideoBitrateBps: Int
        get() = when {
            isThermallyThrottled -> 1_100_000 // step down cleanly under thermal pressure
            batteryPercent < 15 && !isCharging -> 1_200_000
            else -> 1_600_000 // crisp 480p H.264 sweet spot for battery & storage
        }

    val recommendedFps: Int
        get() = if (isThermallyThrottled) 24 else 30

    val ramUsedFraction: Float
        get() = if (totalRamMb <= 0L) 0f
        else ((totalRamMb - availableRamMb).toFloat() / totalRamMb.toFloat()).coerceIn(0f, 1f)
}

/**
 * Hardware telemetry & optimization helper tuned for Vivo T3 Pro 5G (Funtouch OS, Android 14/15/16).
 */
object VivoOptimizer {

    fun readTelemetry(context: Context): DeviceTelemetry {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringOpt = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)

        val (thermalLabel, throttled) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) {
                PowerManager.THERMAL_STATUS_NONE -> "Cool" to false
                PowerManager.THERMAL_STATUS_LIGHT -> "Light" to false
                PowerManager.THERMAL_STATUS_MODERATE -> "Warm" to true
                PowerManager.THERMAL_STATUS_SEVERE -> "Hot (Throttled)" to true
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical" to true
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency" to true
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown Risk" to true
                else -> "Nominal" to false
            }
        } else {
            val hot = tempTenths >= 420
            (if (hot) "Warm" else "Nominal") to hot
        }

        return DeviceTelemetry(
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            batteryPercent = batteryPct,
            batteryTempC = tempTenths / 10f,
            isCharging = charging,
            thermalStatusLabel = thermalLabel,
            isThermallyThrottled = throttled,
            ignoringBatteryOptimizations = ignoringOpt
        )
    }

    /**
     * Opens system Battery Optimization settings without requiring restricted manifest permissions.
     */
    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        )
        return launchFirstResolvable(context, candidates)
    }

    /**
     * Opens Vivo Funtouch OS app settings / autostart screen when available, falling back cleanly
     * to standard Android App Info.
     */
    fun openVivoAppSettings(context: Context): Boolean {
        val candidates = listOf(
            Intent().apply {
                setClassName(
                    "com.vivo.permissionmanager",
                    "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                )
            },
            Intent().apply {
                setClassName(
                    "com.iqoo.secure",
                    "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                )
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        )
        return launchFirstResolvable(context, candidates)
    }

    private fun launchFirstResolvable(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching {
                context.packageManager.resolveActivity(intent, 0) != null
            }.getOrDefault(false)
            if (resolved) {
                return runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
            }
        }
        return false
    }
}
