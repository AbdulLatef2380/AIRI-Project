package com.airi.assistant.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ai.picovoice.porcupine.Porcupine
import com.airi.assistant.R
import com.airi.assistant.assistant.AiriInteractionService
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.concurrent.thread
// P0-V2: TFLite Interpreter for OpenWakeWord inference
import org.tensorflow.lite.Interpreter

/**
 * Foreground service that runs the Picovoice Porcupine on-device wake-word
 * engine and broadcasts [ACTION_WAKE_WORD] when the user says "Hey AIRI".
 *
 * Strict offline guarantee: this service uses NO network, NO Google APIs,
 * and NO RecognizerIntent. Mic audio never leaves the device.
 *
 * If either the AccessKey or the bundled .ppn keyword file is missing the
 * service writes a clear log line and stops itself immediately. The Voice
 * Settings screen surfaces the same status to the user with instructions.
 */
class HotwordService : Service() {

    @Volatile private var porcupine: Porcupine? = null
    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var captureThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var lastWakeAtMs = 0L
    private val microphoneOwner get() = "hotword:$packageName"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "HotwordService onCreate")
        VoiceCaptureArbiter.registerPreemptionHandler(microphoneOwner) { stopCaptureForPreemption() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Hotword: RECORD_AUDIO not granted — refusing foreground start")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!startInForeground()) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (running) return START_STICKY
        if (!VoiceCaptureArbiter.acquire(microphoneOwner)) {
            Log.i(TAG, "Hotword deferred: microphone owned by ${VoiceCaptureArbiter.currentOwner}")
            stopSelf()
            return START_NOT_STICKY
        }

        // A bundled custom model wins, then Porcupine with its key, then the downloaded Vosk model.
        if (OpenWakeWordEngine.status(this).ready) return startWithOpenWakeWord()

        val accessKey = PorcupineEngine.accessKey(this)
        val ppnFile = PorcupineEngine.resolvePpnFile(this)
        if (accessKey.isNotBlank() && ppnFile != null) return startWithPorcupine(accessKey, ppnFile)

        return startWithVosk()
    }

    // ── OpenWakeWord engine path ──────────────────────────────────────────

    private fun startWithOpenWakeWord(): Int {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "OpenWakeWord start denied: RECORD_AUDIO not granted")
            stopSelf()
            return START_NOT_STICKY
        }
        val modelFile = OpenWakeWordEngine.resolveModelFile(this) ?: run {
            Log.w(TAG, "OWW model resolved to null — stopping")
            stopSelf()
            return START_NOT_STICKY
        }

        val frameLength = OpenWakeWordEngine.frameSamples
        val sampleRate  = OpenWakeWordEngine.sampleRate
        val detectionThreshold = OpenWakeWordEngine.threshold(this)

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf, frameLength * 2 * 4)

        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord (OWW) create failed: ${t.message}", t)
            stopSelf()
            return START_NOT_STICKY
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            Log.w(TAG, "AudioRecord (OWW) not initialized — stopping")
            stopSelf()
            return START_NOT_STICKY
        }

        // Load TFLite interpreter
        val interpreter = try {
            org.tensorflow.lite.Interpreter(modelFile)
        } catch (t: Throwable) {
            Log.w(TAG, "TFLite Interpreter init failed: ${t.message}, falling back to Porcupine", t)
            runCatching { rec.release() }
            // Retry with Porcupine
            val accessKey = PorcupineEngine.accessKey(this)
            val ppnFile   = PorcupineEngine.resolvePpnFile(this)
            if (accessKey.isBlank() || ppnFile == null) return startWithVosk()
            return startWithPorcupine(accessKey, ppnFile)
        }

        audioRecord = rec
        running = true

        captureThread = kotlin.concurrent.thread(name = "AiriOWW", isDaemon = true) {
            try {
                rec.startRecording()
                Log.i(TAG, "AIRI HOTWORD_STARTED engine=openWakeWord frameLength=$frameLength sampleRate=$sampleRate")
                val frame   = ShortArray(frameLength)
                // OWW output: single float score in [0,1]
                val output  = Array(1) { FloatArray(1) }

                while (running) {
                    val read = rec.read(frame, 0, frameLength)
                    if (read < frameLength) continue

                    val floatInput = OpenWakeWordEngine.normalizeFrame(frame)
                    val input      = Array(1) { floatInput }
                    try {
                        interpreter.run(input, output)
                        val score = output[0][0]
                        if (score >= detectionThreshold) {
                            Log.i(TAG, "AIRI OWW_DETECTION score=$score")
                            fireWake(engine = "openWakeWord")
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "OWW inference failed: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "OWW capture loop failed: ${t.message}", t)
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                if (audioRecord === rec) audioRecord = null
                runCatching { interpreter.close() }
                running = false
                VoiceCaptureArbiter.release(microphoneOwner)
            }
        }
        return START_STICKY
    }

    // ── Porcupine engine path ─────────────────────────────────────────────

    private fun startWithPorcupine(accessKey: String, ppnFile: java.io.File): Int {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Porcupine start denied: RECORD_AUDIO not granted")
            stopSelf()
            return START_NOT_STICKY
        }
        val pp = try {
            ai.picovoice.porcupine.Porcupine.Builder()
                .setAccessKey(accessKey)
                .setKeywordPath(ppnFile.absolutePath)
                .setSensitivity(VoicePreferencesStore.load(this).wakeWordSensitivity)
                .build(applicationContext)
        } catch (t: Throwable) {
            Log.w(TAG, "Porcupine init failed: ${t.message}", t)
            return startWithVosk()
        }
        porcupine = pp

        val frameLength = pp.frameLength
        val sampleRate  = pp.sampleRate

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf, frameLength * 2 * 4)

        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord create failed: ${t.message}", t)
            runCatching { pp.delete() }
            porcupine = null
            stopSelf()
            return START_NOT_STICKY
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            runCatching { pp.delete() }
            porcupine = null
            Log.w(TAG, "AudioRecord not initialized — stopping")
            stopSelf()
            return START_NOT_STICKY
        }
        audioRecord = rec
        running = true

        captureThread = kotlin.concurrent.thread(name = "AiriPorcupine", isDaemon = true) {
            try {
                rec.startRecording()
                Log.i(TAG, "AIRI HOTWORD_STARTED engine=porcupine frameLength=$frameLength sampleRate=$sampleRate")
                val frame = ShortArray(frameLength)
                while (running) {
                    val read = rec.read(frame, 0, frameLength)
                    if (read <= 0 || read < frameLength) continue
                    val keywordIndex = try { pp.process(frame) } catch (t: Throwable) {
                        Log.w(TAG, "porcupine.process failed: ${t.message}"); -1
                    }
                    if (keywordIndex >= 0) fireWake(engine = "porcupine")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Porcupine capture loop failed: ${t.message}", t)
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                if (audioRecord === rec) audioRecord = null
                running = false
                VoiceCaptureArbiter.release(microphoneOwner)
            }
        }
        return START_STICKY
    }

    // ── Vosk engine path ──────────────────────────────────────────────────

    @SuppressLint("MissingPermission") // checked in onStartCommand
    private fun startWithVosk(): Int {
        if (!VoskWakeEngine.isBundled(this)) {
            Log.w(TAG, "AIRI HOTWORD_DISABLED reason=detector_not_in_build")
            stopSelf()
            return START_NOT_STICKY
        }
        val sampleRate = VoskWakeEngine.SAMPLE_RATE
        val frameLength = sampleRate / 10
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, frameLength * 2 * 4)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord (Vosk) create failed: ${t.message}", t)
            stopSelf()
            return START_NOT_STICKY
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            stopSelf()
            return START_NOT_STICKY
        }
        audioRecord = rec
        running = true
        val sensitivity = VoicePreferencesStore.load(this).wakeWordSensitivity

        captureThread = thread(name = "AiriVoskWake", isDaemon = true) {
            var model: Model? = null
            var recognizer: Recognizer? = null
            try {
                model = Model(VoskWakeEngine.prepare(this).absolutePath)
                val engine = Recognizer(model, sampleRate.toFloat(), VoskWakeEngine.GRAMMAR)
                    .also { recognizer = it }
                engine.setWords(true)
                rec.startRecording()
                Log.i(TAG, "AIRI HOTWORD_STARTED engine=vosk")
                val frame = ShortArray(frameLength)
                // Preemption clears audioRecord, so an old loop never outlives its recorder.
                while (running && audioRecord === rec) {
                    val read = rec.read(frame, 0, frameLength)
                    if (read < 0) break
                    if (read == 0) continue
                    if (engine.acceptWaveForm(frame, read) &&
                        VoskWakeEngine.isWake(engine.result, sensitivity)
                    ) {
                        fireWake(engine = "vosk")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Vosk wake loop failed: ${t.message}", t)
            } finally {
                runCatching { recognizer?.close() }
                runCatching { model?.close() }
                runCatching { rec.stop() }
                runCatching { rec.release() }
                // A preempted loop must not release the lease of the one that replaced it.
                if (audioRecord === rec) {
                    audioRecord = null
                    running = false
                    VoiceCaptureArbiter.release(microphoneOwner)
                }
            }
        }
        return START_STICKY
    }

    private fun fireWake(engine: String = "unknown") {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - lastWakeAtMs < WAKE_COOLDOWN_MS) {
                Log.d(TAG, "Hotword ignored during cooldown")
                return
            }
            lastWakeAtMs = now
        }
        VoiceHealthTracker.wakeDetected()
        VoiceFeedbackPlayer.playReady(this)
        Log.i(TAG, "Hotword detected: engine=$engine")
        Handler(Looper.getMainLooper()).post { openForWake() }
    }

    /**
     * Android blocks a screen opened from the background. The default assistant may show its bar;
     * otherwise the app needs to be visible or allowed over other apps, or the person taps a notice.
     */
    private fun openForWake() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            action = ACTION_WAKE_WORD_TRIGGERED
            putExtra(EXTRA_FROM_WAKE_WORD, true)
        } ?: return
        val process = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        val visible = process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (!visible && !locked && AiriInteractionService.showFromWake()) return
        if (!locked && (visible || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(this))) {
            runCatching { startActivity(launchIntent) }
                .onFailure { Log.w(TAG, "Wake launch failed: ${it.message}") }
        } else {
            notifyWake(launchIntent)
        }
    }

    private fun notifyWake(launchIntent: Intent) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(WAKE_CHANNEL_ID, getString(R.string.voice_wake_word_title), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 1, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notice = NotificationCompat.Builder(this, WAKE_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.voice_wake_tap_title))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setTimeoutAfter(30_000L)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(WAKE_NOTIF_ID, notice) }
    }

    private fun startInForeground(): Boolean {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID, "AIRI Wake Word", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
            nm.createNotificationChannel(ch)
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pi = launchIntent?.let {
            PendingIntent.getActivity(
                this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.hotword_notification_title))
            .setContentText(getString(R.string.hotword_notification_text))
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, notif)
            }
            true
        } catch (error: SecurityException) {
            Log.e(TAG, "Hotword foreground permission rejected", error)
            false
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Hotword foreground start rejected by lifecycle", error)
            false
        }
    }

    private fun stopCaptureForPreemption() {
        running = false
        val recorder = audioRecord
        audioRecord = null
        if (recorder != null) {
            runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
            runCatching { recorder.release() }
        }
        captureThread?.interrupt()
        VoiceCaptureArbiter.release(microphoneOwner)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        try { captureThread?.join(500) } catch (_: Throwable) {}
        captureThread = null
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null
        try { porcupine?.delete() } catch (_: Throwable) {}
        porcupine = null
        VoiceCaptureArbiter.release(microphoneOwner)
        VoiceCaptureArbiter.unregisterPreemptionHandler(microphoneOwner)
        Log.i(TAG, "HotwordService destroyed")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AIRI_VOICE"
        private const val CHANNEL_ID = "airi_hotword"
        private const val NOTIF_ID = 4711
        private const val WAKE_CHANNEL_ID = "airi_wake_detected"
        private const val WAKE_NOTIF_ID = 4712
        private const val WAKE_COOLDOWN_MS = 2_500L


        const val ACTION_WAKE_WORD_TRIGGERED = "com.airi.assistant.action.WAKE_WORD_TRIGGERED"
        const val EXTRA_FROM_WAKE_WORD = "com.airi.assistant.FROM_WAKE_WORD"

        /** True when any wake-word engine has what it needs. */
        fun engineReady(ctx: Context): Boolean =
            VoskWakeEngine.isBundled(ctx) ||
                OpenWakeWordEngine.status(ctx).ready || PorcupineEngine.status(ctx).ready

        /**
         * Starts listening only if the user opted in and it can actually work.
         * Call from a visible screen: in-app voice preempts the microphone and
         * stops this service, so it has to be resumed afterwards.
         */
        fun resumeIfEnabled(ctx: Context) {
            if (!VoicePreferencesStore.current(ctx).hotwordEnabled) return
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) return
            if (!engineReady(ctx)) return
            runCatching { start(ctx) }.onFailure { Log.w(TAG, "Hotword resume refused: ${it.message}") }
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, HotwordService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, HotwordService::class.java))
        }
    }
}
