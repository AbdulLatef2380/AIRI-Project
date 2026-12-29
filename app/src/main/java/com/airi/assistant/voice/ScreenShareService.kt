package com.airi.assistant.voice

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.core.app.NotificationCompat
import com.airi.assistant.R
import com.airi.assistant.computer.vision.ScreenAnalyzer
import com.airi.assistant.core.ServiceLocator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Sends pictures of the screen into the running live conversation, from the person's consent until
 * they stop it, the conversation ends, or the screen turns off. Each changed picture is first read
 * on the device and held back if it looks sensitive. Nothing is written to disk.
 *
 * All projection and image state is confined to the main thread.
 */
class ScreenShareService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val pacer = ScreenFramePacer()
    private var checkedText = ""
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var latest: Image? = null
    private var checkedHash: Int? = null
    private var checkedSafe = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        // A system broadcast: it is delivered to a receiver that is not exported.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) begin(intent) else stopSelf()
        // The consent cannot be replayed, so a restarted service would be useless.
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        // Android requires the typed foreground service before getMediaProjection().
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        if (projection != null) return
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        // The conversation may have ended while Android was asking.
        if (data == null || resultCode != Activity.RESULT_OK ||
            LiveVoiceService.realtime.value.phase == RealtimePhase.OFF
        ) {
            stopSelf()
            return
        }
        runCatching {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val created = requireNotNull(manager.getMediaProjection(resultCode, data))
            projection = created
            // Must be registered before createVirtualDisplay() from Android 14.
            created.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = stopSelf()

                // Sharing a single app reports that app's size, not the screen's.
                override fun onCapturedContentResize(width: Int, height: Int) = resize(width, height)
            }, handler)
            val screen = screenSize()
            val (width, height) = ScreenFramePacer.captureSize(screen.x, screen.y)
            display = created.createVirtualDisplay(
                "airi-screen-share",
                width,
                height,
                resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                newReader(width, height).surface,
                null,
                handler,
            )
            LiveVoiceService.setScreenShare(sharing = true)
            sendFrames()
        }.onFailure {
            Log.w(TAG, "Screen share could not start: ${it.javaClass.simpleName}")
            stopSelf()
        }
    }

    private fun sendFrames() {
        scope.launch {
            val analyzer = ScreenAnalyzer(applicationContext)
            while (isActive) {
                // The privacy level may have been changed since sharing began.
                if (!LiveVoiceService.screenStaysUntilAsked &&
                    !ScreenSharePolicy.allowed(ServiceLocator.execModePrefs)
                ) {
                    stopSelf()
                    return@launch
                }
                try {
                    sendLatest(analyzer)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "Screen picture skipped: ${error.javaClass.simpleName}")
                }
                delay(TICK_MS)
            }
        }
    }

    private suspend fun sendLatest(analyzer: ScreenAnalyzer) {
        // A still screen produces no new image, so the last one is kept and reused.
        val frame = latest?.let(::toBitmap) ?: return
        try {
            val jpeg = withContext(Dispatchers.Default) {
                ByteArrayOutputStream().also { frame.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
            }
            val hash = jpeg.contentHashCode()
            val inTurns = LiveVoiceService.screenStaysUntilAsked
            if (!inTurns && !pacer.shouldSend(hash, SystemClock.elapsedRealtime())) return
            if (hash != checkedHash) {
                val analysis = analyzer.analyze(frame)
                // No preview means the text could not be read, so the picture is not trusted either.
                checkedSafe = analysis.preview != null && analysis.observation.redactedCount == 0
                checkedText = analysis.observation.elements.joinToString("\n") { it.text }
                checkedHash = hash
            }
            scope.ensureActive()
            LiveVoiceService.setScreenShare(sharing = true, withheld = !checkedSafe)
            if (inTurns) {
                LiveVoiceService.offerScreen(
                    if (checkedSafe) {
                        ScreenSnapshot(android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP), checkedText)
                    } else {
                        null
                    },
                )
            } else if (checkedSafe && LiveVoiceService.sendScreenFrame(jpeg)) {
                pacer.sent(hash, SystemClock.elapsedRealtime())
            }
        } finally {
            frame.recycle()
        }
    }

    private fun newReader(width: Int, height: Int): ImageReader {
        val created = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        created.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull()
            if (image != null) {
                latest?.close()
                latest = image
            }
        }, handler)
        reader = created
        return created
    }

    private fun screenSize(): Point {
        val size = Point()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
        return size
    }

    private fun resize(sourceWidth: Int, sourceHeight: Int) {
        val current = display ?: return
        val (width, height) = ScreenFramePacer.captureSize(sourceWidth, sourceHeight)
        if (reader?.width == width && reader?.height == height) return
        val old = reader
        latest?.close()
        latest = null
        current.resize(width, height, resources.displayMetrics.densityDpi)
        current.surface = newReader(width, height).surface
        old?.close()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // From Android 14 the projection callback reports size changes itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val screen = screenSize()
            resize(screen.x, screen.y)
        }
    }

    /** A copy that does not reference the Image buffer. */
    private fun toBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val rowWidth = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(rowWidth, image.height, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        if (rowWidth == image.width) return padded
        val cropped = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        Canvas(cropped).drawBitmap(padded, 0f, 0f, null)
        padded.recycle()
        return cropped
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.screen_share_title), NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.screen_share_title))
            .setContentText(getString(R.string.screen_share_notification))
            .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.screen_share_notification)))
            .setOngoing(true)
            .addAction(0, getString(R.string.screen_share_stop), stop)
            .build()
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        runCatching { unregisterReceiver(screenOff) }
        latest?.close()
        latest = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        LiveVoiceService.setScreenShare(sharing = false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AIRI_SCREEN_SHARE"
        private const val ACTION_START = "com.airi.assistant.voice.SHARE_START"
        private const val ACTION_STOP = "com.airi.assistant.voice.SHARE_STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "airi_screen_share"
        private const val NOTIFICATION_ID = 4_208
        private const val TICK_MS = 1_000L
        private const val JPEG_QUALITY = 70

        @Volatile private var instance: ScreenShareService? = null

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, ScreenShareService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_RESULT_DATA, data),
            )
        }

        /** Safe to call when nothing is being shared. */
        fun stop() {
            instance?.stopSelf()
        }
    }
}
