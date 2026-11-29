package com.airi.assistant.debug

import android.app.Activity
import android.util.Log
import androidx.metrics.performance.JankStats

/**
 * Audit 5.11: debug-only frame-jank logging (JankStats). Lives in the `debug` source set so release
 * builds carry neither the code nor the dependency; MainActivity calls it reflectively.
 *
 * Filter logcat with `adb logcat -s AiriJank`. A frame is reported when it missed its deadline;
 * the per-state list (e.g. scrolling, streaming) shows what the UI was doing at the time.
 */
object JankMonitor {
    private const val TAG = "AiriJank"
    private var stats: JankStats? = null

    @JvmStatic
    fun install(activity: Activity) {
        if (stats != null) return
        stats = JankStats.createAndTrack(activity.window) { frame ->
            if (frame.isJank) {
                val ms = frame.frameDurationUiNanos / 1_000_000
                Log.w(TAG, "jank frame=${ms}ms states=${frame.states.joinToString { "${it.key}=${it.value}" }}")
            }
        }
        stats?.isTrackingEnabled = true
    }
}
