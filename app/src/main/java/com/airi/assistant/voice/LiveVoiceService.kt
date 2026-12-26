package com.airi.assistant.voice

import android.app.Notification
import com.airi.assistant.core.ExecutionTraceGateway
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.voice.realtime.LocalVoicePipeline
import com.airi.assistant.voice.realtime.RealtimeGate
import com.airi.assistant.voice.tts.CloudVoiceSettings
import com.airi.assistant.voice.realtime.RealtimeProviderFactory
import com.airi.assistant.voice.realtime.RealtimeVoiceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.airi.assistant.R

enum class RealtimePhase { OFF, CONNECTING, LISTENING, SPEAKING }

data class RealtimeUi(
    val phase: RealtimePhase = RealtimePhase.OFF,
    val transcript: String = "",
    val error: String? = null,
    val muted: Boolean = false,
    /** Elapsed-realtime when the conversation connected; 0 until then. */
    val connectedAtMs: Long = 0L
)

/**
 * Foreground service owning a cloud realtime voice conversation.
 *
 * The chat screen starts it through [startRealtime] and observes [realtime].
 * The session ends on the End button, the notification action, audio-focus
 * loss or a transport error, and the service then stops itself.
 *
 * On-device voice chat does not use this service; it runs in ChatScreen.
 */
class LiveVoiceService : Service() {

    // ── Core components ───────────────────────────────────────────────────────

    val session = LiveVoiceSession()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile private var realtimeProvider: RealtimeVoiceProvider = LocalVoicePipeline
    @Volatile private var realtimeTransport: RealtimeAudioTransport? = null
    private var foregroundReady = false

    // ── Audio focus () ─────────────────────────────────────────────────

    private lateinit var audioManager: AudioManager

    /**
     * AudioFocusRequest built once in [onCreate] and reused for all
     * [requestAudioFocus] / [abandonAudioFocus] cycles.
     * Null on pre-API-26 devices (handled by the deprecated API below).
     */
    private var audioFocusRequest: AudioFocusRequest? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
            focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            Log.i(TAG, "Audio focus lost; ending conversation")
            if (realtimeTransport != null) endRealtime("focus_lost")
        }
    }

    // ── Service lifecycle ─────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "LiveVoiceService onCreate")
        createNotificationChannel()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Live voice requires RECORD_AUDIO; refusing service start")
            stopSelf()
            return
        }
        foregroundReady = promoteToForeground()
        if (!foregroundReady) {
            stopSelf()
            return
        }

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Build AudioFocusRequest once (API 26+). Pre-26 uses deprecated path.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundReady) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START_REALTIME -> beginRealtime()
            ACTION_STOP -> endRealtime(null)
            ACTION_TOGGLE_MUTE -> toggleMute()
        }
        // A microphone service must never be restarted by the system on its own.
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.i(TAG, "LiveVoiceService onDestroy")
        abandonAudioFocus()
        stopRealtimeDuplex()
        VoiceCaptureArbiter.release(REALTIME_MIC_OWNER)
        VoiceCaptureArbiter.unregisterPreemptionHandler(REALTIME_MIC_OWNER)
        if (realtimeState.value.phase != RealtimePhase.OFF) realtimeState.value = RealtimeUi()
        session.endSession()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(): Boolean {
        val notification = buildNotification(speaking = false)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (error: SecurityException) {
            Log.e(TAG, "Live voice foreground permission rejected", error)
            false
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Live voice foreground start rejected by lifecycle", error)
            false
        }
    }

    // ── Realtime session ──────────────────────────────────────────────────────

    private fun beginRealtime() {
        if (realtimeTransport != null) return
        if (RealtimeSetup.decision(this) != RealtimeGate.Decision.REALTIME) {
            endRealtime("not_configured")
            return
        }
        realtimeState.value = RealtimeUi(RealtimePhase.CONNECTING)
        VoiceCaptureArbiter.registerPreemptionHandler(REALTIME_MIC_OWNER) { endRealtime("microphone_taken") }
        if (!VoiceCaptureArbiter.acquire(REALTIME_MIC_OWNER, preemptExisting = true)) {
            endRealtime("microphone_busy")
            return
        }
        if (!requestAudioFocus()) {
            endRealtime("focus_denied")
            return
        }
        startConfiguredRealtimeDuplex(getString(R.string.realtime_system_prompt), "")
    }

    private fun toggleMute() {
        val transport = realtimeTransport ?: return
        transport.muted = !transport.muted
        realtimeState.value = realtimeState.value.copy(muted = transport.muted)
    }

    /** Ends the session, releases the microphone and stops the service. Safe to call twice. */
    private fun endRealtime(error: String?) {
        val phase = realtimeState.value.phase
        if (phase != RealtimePhase.OFF) {
            if (error != null) {
                VoiceHealthTracker.error(error)
                VoiceFeedbackPlayer.playError(applicationContext)
            } else if (realtimeState.value.connectedAtMs > 0L) {
                VoiceHealthTracker.sessionCompleted()
            }
        }
        // A later call (e.g. transport failure after the first) must not erase the reason.
        if (phase != RealtimePhase.OFF || error != null) {
            realtimeState.value = RealtimeUi(error = error)
        }
        VoiceCaptureArbiter.release(REALTIME_MIC_OWNER)
        stopRealtimeDuplex()
        abandonAudioFocus()
        session.endSession()
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    private fun publishPhase(phase: RealtimePhase) {
        val current = realtimeState.value
        if (current.phase == phase || current.phase == RealtimePhase.OFF) return
        val connectedAt = current.connectedAtMs.takeIf { it > 0L } ?: android.os.SystemClock.elapsedRealtime()
        realtimeState.value = current.copy(phase = phase, connectedAtMs = connectedAt)
        updateNotification(speaking = phase == RealtimePhase.SPEAKING)
    }

    // ── Transport ─────────────────────────────────────────────────────────────

    /** Start the provider-backed PCM duplex path after a provider is selected. */
    private fun startConfiguredRealtimeDuplex(systemPrompt: String, voiceId: String = "alloy") {
        val requested = VoicePreferencesStore.load(this).cloudVoiceProvider
        val provider = RealtimeProviderFactory.create(requested)
        if (provider === LocalVoicePipeline) {
            Log.i(TAG, "AIRI REALTIME_CONFIGURED_LOCAL")
            return
        }
        val cloudProvider = when (provider) {
            is com.airi.assistant.voice.realtime.GeminiLiveProvider -> CloudProvider.GEMINI
            is com.airi.assistant.voice.realtime.OpenAIRealtimeProvider -> CloudProvider.OPENAI
            else -> null
        }
        val apiKey = cloudProvider?.let { SecureApiKeyStore(applicationContext).getKey(it) }
        if (apiKey.isNullOrBlank() || CloudVoiceSettings.blockedByLocalOnly()) {
            Log.w(TAG, "AIRI REALTIME_CONFIGURED_REJECTED provider=$requested")
            endRealtime("not_configured")
            return
        }
        realtimeProvider = provider
        startRealtimeDuplex(systemPrompt, apiKey, voiceId)
    }

    private fun startRealtimeDuplex(systemPrompt: String, apiKey: String, voiceId: String = "alloy") {
        if (realtimeProvider === LocalVoicePipeline || !realtimeProvider.supportsBidirectionalStreaming) {
            Log.w(TAG, "AIRI REALTIME_DUPLEX_REJECTED provider=${realtimeProvider.name}")
            return
        }
        stopRealtimeDuplex()
        val sessionId = session.beginSession()
        val transport = RealtimeAudioTransport(
            context = applicationContext,
            provider = realtimeProvider,
            parentScope = serviceScope,
            listener = object : RealtimeAudioTransport.Listener {
                private var replyFinished = true

                override fun onStarted() {
                    VoiceHealthTracker.sessionStarted()
                    VoiceFeedbackPlayer.playReady(applicationContext)
                    publishPhase(RealtimePhase.LISTENING)
                    Log.i(TAG, "AIRI REALTIME_DUPLEX_READY session=$sessionId")
                }

                override fun onInputLevel(level: Float) {
                    inputLevel.value = level
                }

                override fun onOutputFrame(samples: Int) {
                    serviceScope.launch {
                        if (!session.isActive(sessionId)) return@launch
                        session.onRealtimeResponseStarted()
                        publishPhase(RealtimePhase.SPEAKING)
                    }
                }

                override fun onResponseText(text: String) {
                    if (!session.isActive(sessionId)) return
                    // Assistant output: never publish it on the user-input transcript bus,
                    // otherwise ChatViewModel would submit the reply again.
                    val previous = if (replyFinished) "" else realtimeState.value.transcript
                    replyFinished = false
                    val full = (previous + text).takeLast(MAX_TRANSCRIPT_CHARS)
                    realtimeState.value = realtimeState.value.copy(transcript = full)
                    session.emitAssistantTranscript(full)
                }

                override fun onTurnEvent(event: RealtimeVoiceProvider.TurnEvent) {
                    if (!session.isActive(sessionId)) return
                    replyFinished = true
                    if (event == RealtimeVoiceProvider.TurnEvent.INTERRUPTED) {
                        session.onBargeIn()
                        session.onResumeListening()
                    } else {
                        session.onTurnComplete()
                        session.onListenStart()
                    }
                    publishPhase(RealtimePhase.LISTENING)
                }

                override fun onError(reason: String) {
                    Log.w(TAG, "AIRI REALTIME_DUPLEX_ERROR reason=$reason")
                    if (session.isActive(sessionId)) endRealtime(reason)
                }
            }
        )
        realtimeTransport = transport
        serviceScope.launch {
            val result = transport.start(systemPrompt, apiKey, voiceId)
            if (result is RealtimeVoiceProvider.ConnectResult.Failure && realtimeTransport === transport) {
                endRealtime(result.reason)
            }
        }
    }

    private fun stopRealtimeDuplex() {
        val transport = realtimeTransport ?: return
        realtimeTransport = null
        transport.stop()
        // Not serviceScope: it is cancelled in onDestroy, which would leave the socket open.
        teardownScope.launch {
            transport.stopAndDisconnect()
            transport.destroy()
        }
    }

    // ── Audio focus helpers ───────────────────────────────────────────────────

    /**
     * Request transient audio focus from the system.
     * Returns true if granted, false if denied.
     */
    @Suppress("DEPRECATION")
    private fun requestAudioFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = audioFocusRequest ?: return true  // defensive: proceed if not built
            audioManager.requestAudioFocus(req)
        } else {
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                audioManager.abandonAudioFocus(audioFocusListener)
            }
        }.onFailure { e -> Log.w(TAG, "abandonAudioFocus failed: ${e.message}") }
    }

    // ── Notification management ───────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AIRI Voice Session",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active while AIRI voice is enabled"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(speaking: Boolean): Notification {
        val title = "AIRI"
        val text = getString(
            if (speaking) R.string.voice_service_notification_speaking
            else R.string.voice_service_notification_listening
        )

        val stopIntent = Intent(this, LiveVoiceService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.voice_service_notification_stop), stopPi)
            .build()
    }

    private fun updateNotification(speaking: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(speaking))
    }

    // ── Companion ─────────────────────────────────────────────────────────────

    companion object {
        private const val TAG             = "LiveVoiceService"
        private const val CHANNEL_ID      = "airi_voice_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_TOGGLE_MUTE = "com.airi.assistant.action.VOICE_MUTE"
        const val ACTION_START_REALTIME = "com.airi.assistant.action.VOICE_REALTIME"
        private const val REALTIME_MIC_OWNER = "live-voice-realtime"
        private const val MAX_TRANSCRIPT_CHARS = 2_000
        private val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        private val realtimeState = MutableStateFlow(RealtimeUi())
        val realtime: StateFlow<RealtimeUi> = realtimeState

        /** Separate from [realtime] so 50 updates a second redraw only the indicator. */
        private val inputLevel = MutableStateFlow(0f)
        val microphoneLevel: StateFlow<Float> = inputLevel

        fun toggleMute(context: Context) {
            context.startService(
                Intent(context, LiveVoiceService::class.java).setAction(ACTION_TOGGLE_MUTE)
            )
        }

        /** Call only while the app is visible and RECORD_AUDIO is granted. */
        fun startRealtime(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LiveVoiceService::class.java).setAction(ACTION_START_REALTIME)
            )
        }

        fun dismissError() {
            if (realtimeState.value.phase == RealtimePhase.OFF) realtimeState.value = RealtimeUi()
        }

        const val ACTION_STOP = "com.airi.assistant.action.VOICE_STOP"

        fun stop(context: Context) {
            context.startService(
                Intent(context, LiveVoiceService::class.java).apply { action = ACTION_STOP }
            )
        }
    }
}
