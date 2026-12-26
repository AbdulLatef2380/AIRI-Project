package com.airi.assistant.computer.capture

import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Display
import androidx.core.app.NotificationCompat
import com.airi.assistant.R
import com.airi.assistant.computer.session.ComputerUseSessions
import com.airi.assistant.computer.vision.ScreenAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Holds one MediaProjection for the duration of a session. A frame is converted and analysed when
 * the person asks for it, and after each native action AIRI starts during the session. Frames stay in memory and are never written to disk or uploaded.
 *
 * All projection and frame state is confined to the main thread.
 */
class ScreenCaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var captureJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startProjection(intent)
            ACTION_CAPTURE -> capture(intent.getLongExtra(EXTRA_DELAY_MS, DEFAULT_DELAY_MS))
            ACTION_STEP -> captureStep(
                intent.getStringExtra(EXTRA_EXECUTION_ID).orEmpty(),
                intent.getStringExtra(EXTRA_ACTION_ID).orEmpty(),
            )
            ACTION_STOP -> {
                ComputerUseSessions.shared.stop()
                stopSelf()
            }
            else -> stopSelf()
        }
        // The consent token cannot be replayed, so a restarted service would be useless.
        return START_NOT_STICKY
    }

    private fun startProjection(intent: Intent) {
        // Android requires the typed foreground service before getMediaProjection().
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (projection != null) return
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return
        }
        runCatching {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val created = requireNotNull(manager.getMediaProjection(resultCode, data))
            projection = created
            // Must be registered before createVirtualDisplay() from Android 14.
            created.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    ComputerUseSessions.shared.stop()
                    stopSelf()
                }
            }, handler)
            val (width, height) = screenSize()
            val surfaceReader = newReader(width, height)
            display = created.createVirtualDisplay(
                "airi-computer-use",
                width,
                height,
                resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surfaceReader.surface,
                null,
                handler,
            )
            _active.value = true
        }.onFailure {
            ComputerUseSessions.shared.stop()
            stopSelf()
        }
    }

    private fun newReader(width: Int, height: Int): ImageReader {
        val created = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        created.setOnImageAvailableListener({ source ->
            // Keep only the newest frame; a static screen produces no further callbacks.
            val image = runCatching { source.acquireLatestImage() }.getOrNull()
            if (image != null) {
                latest?.close()
                latest = image
            }
        }, handler)
        reader = created
        return created
    }

    private fun screenSize(): Pair<Int, Int> {
        val size = Point()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
        return size.x to size.y
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val current = display ?: return
        val (width, height) = screenSize()
        if (reader?.width == width && reader?.height == height) return
        val old = reader
        latest?.close()
        latest = null
        current.resize(width, height, resources.displayMetrics.densityDpi)
        current.surface = newReader(width, height).surface
        old?.close()
    }

    private fun capture(delayMs: Long) {
        if (projection == null) return
        val session = ComputerUseSessions.shared
        val sessionId = session.beginCapture() ?: return
        captureJob?.cancel()
        captureJob = scope.launch {
            try {
                // Gives the person time to bring the target app to the front.
                delay(delayMs.coerceIn(0L, 15_000L))
                val frame = latest?.let(::toBitmap)
                if (frame == null) {
                    session.failed(sessionId, ERROR_NO_FRAME)
                    return@launch
                }
                val analysis = ScreenAnalyzer(applicationContext).analyze(frame)
                session.observed(sessionId, analysis.observation)
                if (session.state.value.observation?.id == analysis.observation.id) {
                    _preview.value = analysis.preview
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                session.failed(sessionId, ERROR_CAPTURE)
            }
        }
    }

    /** Records the screen shortly after an action, without touching the session's observation. */
    private fun captureStep(executionId: String, actionId: String) {
        if (projection == null) {
            stopSelf() // a request that arrived after Stop must not leave an idle service behind
            return
        }
        if (executionId.isEmpty() || actionId.isEmpty()) return
        val ticket = stepFrames.ticket()
        scope.launch {
            try {
                delay(STEP_SETTLE_MS)
                // Still on AIRI means the other app never opened; do not keep a picture of this chat.
                if (airiIsOnScreen()) return@launch
                val frame = latest?.let(::toBitmap) ?: return@launch
                val analysis = ScreenAnalyzer(applicationContext).analyze(frame)
                // OCR can miss text, so a screen with anything sensitive is withheld, not just masked.
                val safe = analysis.preview?.takeIf { analysis.observation.redactedCount == 0 }
                stepFrames.put(executionId, actionId, safe?.let(::thumbnail), ticket)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A missing picture must never affect the action it describes.
            }
        }
    }

    /** A foreground service alone ranks below FOREGROUND; only a visible activity reaches it. */
    private fun airiIsOnScreen(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun thumbnail(source: Bitmap): Bitmap {
        if (source.width <= THUMBNAIL_WIDTH) return source
        val height = source.height * THUMBNAIL_WIDTH / source.width
        return Bitmap.createScaledBitmap(source, THUMBNAIL_WIDTH, height, true)
    }

    /** Always returns a mutable copy that does not reference the Image buffer. */
    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val rowWidth = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(rowWidth, image.height, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        if (rowWidth == image.width) return padded
        // A createBitmap() sub-region is immutable, and the analyzer paints over redacted lines.
        val cropped = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        Canvas(cropped).drawBitmap(padded, 0f, 0f, null)
        padded.recycle()
        return cropped
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.computer_use_title), NotificationManager.IMPORTANCE_LOW),
        )
        fun action(name: String, code: Int) = PendingIntent.getService(
            this,
            code,
            Intent(this, ScreenCaptureService::class.java).setAction(name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.computer_use_title))
            .setContentText(getString(R.string.computer_use_notification))
            .setOngoing(true)
            .addAction(0, getString(R.string.computer_use_capture), action(ACTION_CAPTURE, 1))
            .addAction(0, getString(R.string.computer_use_stop), action(ACTION_STOP, 2))
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        _active.value = false
        _preview.value = null
        stepFrames.clear()
        latest?.close()
        latest = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        super.onDestroy()
    }

    companion object {
        const val ERROR_NO_FRAME = "no_frame"
        const val ERROR_CAPTURE = "capture_failed"
        private const val ACTION_START = "com.airi.assistant.computer.START"
        private const val ACTION_CAPTURE = "com.airi.assistant.computer.CAPTURE"
        private const val ACTION_STOP = "com.airi.assistant.computer.STOP"
        private const val ACTION_STEP = "com.airi.assistant.computer.STEP"
        private const val EXTRA_EXECUTION_ID = "execution_id"
        private const val EXTRA_ACTION_ID = "action_id"
        private const val STEP_SETTLE_MS = 2_000L
        private const val THUMBNAIL_WIDTH = 480
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val EXTRA_DELAY_MS = "delay_ms"
        private const val DEFAULT_DELAY_MS = 5_000L
        private const val CHANNEL_ID = "airi_computer_use"
        private const val NOTIFICATION_ID = 4_207

        private val _active = MutableStateFlow(false)
        val active: StateFlow<Boolean> = _active.asStateFlow()

        private val _preview = MutableStateFlow<Bitmap?>(null)
        val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun capture(context: Context, delayMs: Long = DEFAULT_DELAY_MS) {
            context.startService(
                Intent(context, ScreenCaptureService::class.java)
                    .setAction(ACTION_CAPTURE)
                    .putExtra(EXTRA_DELAY_MS, delayMs),
            )
        }

        val stepFrames = StepFrames<Bitmap>()

        @Volatile private var instance: ScreenCaptureService? = null

        /** Ends any capture and drops every picture, for sign-out and account data deletion. */
        fun shutdown() {
            ComputerUseSessions.shared.stop()
            stepFrames.clear()
            instance?.stopSelf()
        }

        /** Does nothing unless the person has a capture session running. */
        fun captureStep(context: Context, executionId: String, actionId: String) {
            if (!_active.value) return
            runCatching {
                context.startService(
                    Intent(context, ScreenCaptureService::class.java)
                        .setAction(ACTION_STEP)
                        .putExtra(EXTRA_EXECUTION_ID, executionId)
                        .putExtra(EXTRA_ACTION_ID, actionId),
                )
            }
        }

        fun stop(context: Context) {
            ComputerUseSessions.shared.stop()
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }
}
