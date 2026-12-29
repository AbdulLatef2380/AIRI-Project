package com.airi.assistant.core

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Logs the main thread's stack to AIRI_TRACE when it stops answering, while an
 * activity is visible. Stack frames hold class and method names only.
 */
object MainThreadStallMonitor {
    private const val STALL_MS = 700L
    private const val INTERVAL_MS = 1_000L
    private const val MAX_FRAMES = 20

    private val gate = Object()
    @Volatile private var startedActivities = 0
    private var installed = false

    /** Call once from Application.onCreate, on the main thread. */
    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                synchronized(gate) {
                    startedActivities++
                    gate.notifyAll()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                synchronized(gate) { startedActivities = (startedActivities - 1).coerceAtLeast(0) }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        Thread(::watch, "airi-stall-monitor").apply { isDaemon = true }.start()
    }

    private fun watch() {
        val main = Looper.getMainLooper()
        val handler = Handler(main)
        try {
            while (true) {
                // Parked while in the background, so it costs no wake-ups there.
                synchronized(gate) { while (startedActivities == 0) gate.wait() }
                val answered = CountDownLatch(1)
                val postedAt = SystemClock.uptimeMillis()
                handler.post { answered.countDown() }
                if (!answered.await(STALL_MS, TimeUnit.MILLISECONDS)) {
                    val stack = main.thread.stackTrace.take(MAX_FRAMES)
                    AiriTrace.line("main_stall detected over_ms=$STALL_MS", Log.WARN)
                    stack.forEach { AiriTrace.line("main_stall   at $it", Log.WARN) }
                    answered.await()
                    AiriTrace.line("main_stall ended total_ms=${SystemClock.uptimeMillis() - postedAt}", Log.WARN)
                }
                Thread.sleep(INTERVAL_MS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
