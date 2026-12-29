package com.airi.assistant.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.airi.assistant.R

/**
 * Pure "keep the process alive" foreground service for an in-flight LLM
 * generation (local llama.cpp decode or a streaming cloud call).
 *
 * Root cause fixed: AIRI had no foreground service covering generation, so
 * once the user left the app (backgrounded, screen locked, or swiped it
 * from Recents) Android was free to deprioritize or kill the process at
 * any point — cutting a response off mid-stream with nothing shown to the
 * user and nothing to resume from. `FOREGROUND_SERVICE_TYPE_DATA_SYNC` is
 * the correct type here: this is a data-producing background operation
 * (not audio/location/camera), matching the permission AIRI already
 * declares (`FOREGROUND_SERVICE_DATA_SYNC`, already used for WorkManager).
 *
 * This service intentionally does NOT re-implement generation. It is
 * started right before [com.airi.assistant.ui.viewmodel.ChatViewModel]
 * kicks off the generation job on [com.airi.assistant.core.AppScope] and
 * stopped the moment that generation finishes (success, error, or user
 * cancel) via `finishGeneration()`. Its only job is to hold the process at
 * foreground priority for that window. Tapping the notification returns to
 * the chat, where the existing stop/cancel button in ChatScreen works as
 * before — this service has no stop action of its own, it just mirrors the
 * ViewModel's generation lifecycle.
 */
class AIGenerationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val started = startInForeground()
        if (!started) {
            Log.w(TAG, "AIGenerationService: foreground start rejected, stopping self")
            stopSelf(startId)
        }
        // Not START_STICKY: if the process is killed outright, there is no partial
        // generation left to resume inside this service — recovery is handled by
        // StreamCheckpointStore on the next cold start. Re-creating this service
        // with no generation to anchor it would just show a dangling notification.
        return START_NOT_STICKY
    }

    private fun startInForeground(): Boolean {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "AIRI Generation", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
            nm.createNotificationChannel(channel)
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPi = launchIntent?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.generation_notification_title))
            .setContentText(getString(R.string.generation_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, notification)
            }
            true
        } catch (error: SecurityException) {
            Log.e(TAG, "AIGenerationService: foreground permission rejected", error)
            false
        } catch (error: IllegalStateException) {
            // e.g. app backgrounded before the startForegroundService() call was
            // dispatched on API 31+ background-start limits.
            Log.e(TAG, "AIGenerationService: foreground start rejected by lifecycle", error)
            false
        }
    }

    override fun onDestroy() {
        Log.i(TAG, "AIGenerationService destroyed")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AIRI_GEN_SERVICE"
        private const val CHANNEL_ID = "airi_generation"
        private const val NOTIF_ID = 4712

        /** Call right before the generation job is started. Safe to call repeatedly. */
        fun start(context: Context) {
            val intent = Intent(context, AIGenerationService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (error: Throwable) {
                // Never let a foreground-service rejection (e.g. background start
                // limits) take down generation itself — the coroutine on AppScope
                // still runs, just with no extra process-priority protection.
                Log.w(TAG, "AIGenerationService: start() failed, continuing without it: ${error.message}")
            }
        }

        /** Call the moment generation finishes (success, error, or cancel). Safe to call repeatedly. */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AIGenerationService::class.java)) }
        }
    }
}
