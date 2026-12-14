package com.airi.assistant.ai.adaptive

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock

/** One-shot sampler. RuntimeSupervisor remains the only polling owner. */
object AndroidResourceSnapshot {
    fun collect(context: Context): DeviceResourceSnapshot {
        val app = context.applicationContext
        val memory = ActivityManager.MemoryInfo()
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.getMemoryInfo(memory)
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (pm?.currentThermalStatus ?: -1) {
                PowerManager.THERMAL_STATUS_CRITICAL -> ThermalLevel.CRITICAL
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
                PowerManager.THERMAL_STATUS_LIGHT, PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NOMINAL
                else -> ThermalLevel.UNKNOWN
            }
        } else ThermalLevel.UNKNOWN
        val pressure = when {
            memory.lowMemory -> MemoryPressure.CRITICAL
            memory.availMem > 0L && memory.availMem < 600L * 1024L * 1024L -> MemoryPressure.LOW
            memory.availMem > 0L -> MemoryPressure.NORMAL
            else -> MemoryPressure.UNKNOWN
        }
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeMb = runCatching { stat.availableBytes / (1024L * 1024L) }.getOrNull()
        val battery = app.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPercent = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        return DeviceResourceSnapshot(
            totalRamMb = memory.totalMem.takeIf { it > 0 }?.div(1024L * 1024L),
            availableRamMb = memory.availMem.takeIf { it > 0 }?.div(1024L * 1024L),
            cpuCores = Runtime.getRuntime().availableProcessors().takeIf { it > 0 },
            thermal = thermal,
            batteryPercent = batteryPercent,
            powerSave = pm?.isPowerSaveMode == true,
            freeStorageMb = freeMb,
            memoryPressure = pressure,
            timestampElapsedMs = SystemClock.elapsedRealtime(),
        )
    }
}
