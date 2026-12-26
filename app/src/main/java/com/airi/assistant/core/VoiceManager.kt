package com.airi.assistant.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.airi.assistant.domain.permission.PermissionService
import com.airi.assistant.voice.FullDuplexVadEngine
import com.airi.assistant.voice.VoiceCaptureArbiter
import com.airi.assistant.voice.tts.CloudSpeechSynthesizer
import com.airi.assistant.voice.tts.SpeechBudget
import com.airi.assistant.voice.tts.SpeechChunker
import com.airi.assistant.voice.tts.SpeechSynthesizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * VoiceManager — single owner of all real-time audio for AIRI.
 *
 * Subsystems:
 *   1. Speech output       — platform TTS; opt-in Azure cloud voice with device fallback.
 *   2. Full-duplex VAD     — FullDuplexVadEngine (on-device RMS energy model).
 *
 * Speech recognition lives with its caller (VoskEngine in ChatScreen) and the
 * wake word in HotwordService.
 *
 * ─────────────────────────────────────────────────────────────────────────
 * FULL-DUPLEX VAD STATE MACHINE
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   TTS speaks      →  startVad() creates FullDuplexVadEngine (VOICE_COMMUNICATION)
 *   User speaks     →  VAD speech frames → onVoiceDetected on Main
 *   Interrupt fired →  1. thisEngine.stop()     ← MIC RELEASED SYNCHRONOUSLY
 *                      2. silenceOutput()       ← TTS STOPPED
 *                      3. listener.onVadInterrupted()  ← caller starts STT
 *                      (VoskEngine can now safely open VOICE_RECOGNITION)
 *   TTS ends naturally → stopVad("tts_done") stops engine
 *
 * ─────────────────────────────────────────────────────────────────────────
 * RACE CONDITION PREVENTION
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   [vadEngineRef]    — AtomicReference<FullDuplexVadEngine?>.
 *                       Identity check in onVoiceDetected: compareAndSet
 *                       ensures only the CURRENT engine can fire an interrupt.
 *                       Stale callbacks from replaced engines are dropped.
 *
 *   [vadInterruptFired] — AtomicBoolean CAS gate per TTS turn.
 *                         First speech frame wins. All subsequent frames from
 *                         the same or overlapping detections are dropped.
 *
 *   These two guards together prevent:
 *     a) Double-interrupt within the same VAD session
 *     b) Late-arriving callback from a stopped engine
 *     c) Natural TTS-end racing against a VAD detection
 *
 * ─────────────────────────────────────────────────────────────────────────
 * STREAMING TTS — lastQueuedUtteranceId + ttsStreamActive
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   onDone fires for EVERY QUEUE_ADD utterance, not just the last.
 *   We fire onSpeakingDone() only when BOTH conditions hold:
 *     (a) utteranceId == lastQueuedUtteranceId (this is the final chunk)
 *     (b) !ttsStreamActive (ttsStreamFlush() has been called)
 *
 *   ttsStreamFlush() always queues a sentinel utterance (even for empty
 *   tail) so lastQueuedUtteranceId always points to a real onDone event.
 *
 * ─────────────────────────────────────────────────────────────────────────
 * AUDIO SOURCE EXCLUSIVITY
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   VAD    uses VOICE_COMMUNICATION (AEC pipeline, HW echo cancellation).
 *   Vosk   uses VOICE_RECOGNITION   (different DSP path, different handle).
 *   They NEVER overlap — VAD is created only when TTS is playing (Vosk idle),
 *   and its AudioRecord is released SYNCHRONOUSLY in stop() before the
 *   onVadInterrupted() callback even returns.
 */
class VoiceManager(
    private val context: Context,
    private val listener: VoiceListener
) {

    private val permissionService = PermissionService(context.applicationContext)
    @Volatile private var isDestroyed = false
    private val microphoneOwner = "voice-manager:${UUID.randomUUID()}"

    // ─────────────────────────────────────────────────────────────────────
    // Public listener interface
    // ─────────────────────────────────────────────────────────────────────

    interface VoiceListener {
        fun onError(error: String)
        fun onSpeakingStarted()           = Unit
        fun onSpeakingDone()              = Unit
        /**
         * Fired on the MAIN thread when full-duplex VAD confirms user speech
         * during TTS playback. TTS has ALREADY been stopped and the VAD
         * microphone has ALREADY been released before this is called.
         * The caller should immediately start STT.
         *
         * onSpeakingDone() is NOT fired for the interrupted utterance.
         */
        fun onVadInterrupted() = Unit
    }

    // ─────────────────────────────────────────────────────────────────────
    // TTS
    // ─────────────────────────────────────────────────────────────────────


    // ── AudioFocus — claimed when TTS starts, released when it stops ──────────
    // Without AudioFocus, TTS audio fights with music apps and notification
    // sounds causing distortion or dropped utterances. With it, media pauses
    // automatically. Focus is abandoned in stopSpeaking() and destroy().
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var audioFocusHeld = false
    private val audioFocusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { focusChange ->
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        Log.i(TAG, "AIRI AUDIO_FOCUS_LOST transient=${focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT}")
                        audioFocusHeld = false
                        // Stop TTS if focus is permanently lost (another app took over)
                        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                            stopSpeaking()
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        Log.d(TAG, "AIRI AUDIO_FOCUS_REGAINED")
                        audioFocusHeld = true
                    }
                }
            }
            .build()
    } else null

    // Tracks the utteranceId of the most-recently queued TTS chunk.
    // onSpeakingDone fires only when onDone receives this exact id AND
    // ttsStreamActive is false (ttsStreamFlush has been called).
    private val lastQueuedUtteranceId = AtomicReference<String?>(null)
    @Volatile private var ttsRequestedAtMs = 0L

    private val utteranceSequence = AtomicInteger(0)

    private val chunker = SpeechChunker()
    private val speechBudget = SpeechBudget()
    @Volatile private var ttsStreamActive = false

    // ─────────────────────────────────────────────────────────────────────
    // Threading
    // ─────────────────────────────────────────────────────────────────────

    private val mainHandler = Handler(Looper.getMainLooper())

    // ─────────────────────────────────────────────────────────────────────
    // Full-duplex VAD
    // ─────────────────────────────────────────────────────────────────────

    // AtomicReference for thread-safe engine swap and identity checks.
    private val vadEngineRef = AtomicReference<FullDuplexVadEngine?>(null)

    // Separate scope so cancellation of STT never reaches VAD and vice versa.
    private val vadScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Per-turn CAS gate. Set to false in startVad(), true on first detection
    // or in stopVad(). Prevents double-interrupt within the same session.
    private val vadInterruptFired = AtomicBoolean(true) // starts "fired" (inactive)

    // Prevents double-startVad during rapid TTS resets.
    @Volatile private var vadArmed = false

    // ─────────────────────────────────────────────────────────────────────
    // INIT
    // ─────────────────────────────────────────────────────────────────────

    init {
        // Another capture owner (in-chat STT) must not record over our own playback.
        VoiceCaptureArbiter.registerPreemptionHandler(microphoneOwner) {
            stopSpeaking()
        }
    }

    private val synthesizer: SpeechSynthesizer =
        CloudSpeechSynthesizer(context.applicationContext, buildSynthesizerCallbacks())

    // ─────────────────────────────────────────────────────────────────────
    // UTTERANCE PROGRESS
    // ─────────────────────────────────────────────────────────────────────

    private fun buildSynthesizerCallbacks() = object : SpeechSynthesizer.Callbacks {

        override fun onUtteranceStart(utteranceId: String) {
            Log.d(TAG, "AIRI TTS_UTTERANCE_START id=$utteranceId")
            val requestedAt = ttsRequestedAtMs
            if (requestedAt > 0L) {
                com.airi.assistant.voice.VoiceHealthTracker.firstAudioLatency(
                    (System.currentTimeMillis() - requestedAt).coerceAtLeast(0L)
                )
                ttsRequestedAtMs = 0L
            }
            postToMain { listener.onSpeakingStarted() }
        }

        override fun onUtteranceDone(utteranceId: String) {
            Log.d(TAG, "AIRI TTS_UTTERANCE_DONE id=$utteranceId streaming=$ttsStreamActive")
            finishTurnIfFinal(utteranceId, "tts_done_final_utterance")
        }

        override fun onUtteranceError(utteranceId: String) {
            Log.w(TAG, "AIRI TTS_UTTERANCE_ERROR id=$utteranceId")
            com.airi.assistant.voice.VoiceHealthTracker.error("tts_error")
            com.airi.assistant.voice.VoiceFeedbackPlayer.playError(context)
            // A failed middle chunk must not end a turn that still has audio queued.
            finishTurnIfFinal(utteranceId, "tts_error")
        }
    }

    /**
     * Ends the turn only for the last queued utterance once streaming is flushed;
     * otherwise a fast engine would re-arm STT between two chunks.
     */
    private fun finishTurnIfFinal(utteranceId: String, reason: String) {
        if (ttsStreamActive || utteranceId != lastQueuedUtteranceId.get()) return
        finishTurn(reason)
    }

    private fun finishTurn(reason: String) {
        stopVad(reason)
        abandonAudioFocus()
        // Always posted: callers may still be updating their own state.
        mainHandler.post {
            com.airi.assistant.core.analytics.ProofLogger.log("VOICE_STATE", "IDLE")
            com.airi.assistant.core.debug.RuntimeStore.update { copy(voiceState = "IDLE") }
            listener.onSpeakingDone()
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // TTS — ONE-SHOT
    // ─────────────────────────────────────────────────────────────────────

    fun speak(text: String) {
        ttsStreamActive = false
        chunker.reset()
        val speakableText = com.airi.assistant.voice.SpeechTextPreprocessor.prepare(
            text,
            com.airi.assistant.voice.VoicePreferencesStore.current(context).responseStyle
        )
        if (!synthesizer.isReady || speakableText.isBlank()) {
            Log.w(TAG, "speak() skipped ready=${synthesizer.isReady}")
            finishTurn("tts_skipped")
            return
        }
        requestAudioFocus()
        ttsRequestedAtMs = System.currentTimeMillis()
        val utteranceId = nextUtteranceId()
        lastQueuedUtteranceId.set(utteranceId)
        // flush clears any stale streaming chunks before speaking.
        if (!synthesizer.speak(speakableText, utteranceId, flush = true)) {
            finishTurn("tts_rejected")
            return
        }
        markSpeaking()
        Log.i(TAG, "AIRI TTS_SPEAK chars=${speakableText.length} utteranceId=$utteranceId")
        startVad()
    }

    private fun nextUtteranceId(): String = "airi_${utteranceSequence.incrementAndGet()}"

    private fun markSpeaking() {
        com.airi.assistant.core.analytics.ProofLogger.log("VOICE_STATE", "SPEAKING")
        com.airi.assistant.core.debug.RuntimeStore.update { copy(voiceState = "SPEAKING") }
    }

    // ─────────────────────────────────────────────────────────────────────
    // TTS — STREAMING
    // ─────────────────────────────────────────────────────────────────────

    fun ttsStreamReset() {
        chunker.reset()
        speechBudget.reset()
        ttsStreamActive = true
        ttsRequestedAtMs = System.currentTimeMillis()
        Log.i(TAG, "AIRI TTS_STREAM_RESET")
    }

    fun ttsStreamAppend(delta: String) {
        if (!ttsStreamActive) return
        val chunks = chunker.append(delta)
        var queued = 0
        for (chunk in chunks) {
            if (queueChunk(chunk)) queued++
        }
        if (queued > 0) {
            requestAudioFocus()
            markSpeaking()
            Log.i(TAG, "AIRI TTS_STREAM_FLUSH chunks=$queued")
            startVad()
        }
    }

    private fun queueChunk(raw: String): Boolean {
        if (!synthesizer.isReady) return false
        val style = com.airi.assistant.voice.VoicePreferencesStore.current(context).responseStyle
        val speakable = com.airi.assistant.voice.SpeechTextPreprocessor.prepare(raw)
        if (!speechBudget.admit(raw, speakable, style)) return false
        val utteranceId = nextUtteranceId()
        if (!synthesizer.speak(speakable, utteranceId, flush = false)) return false
        lastQueuedUtteranceId.set(utteranceId)
        return true
    }

    /**
     * Speaks the unterminated tail, then queues a silent sentinel so
     * [lastQueuedUtteranceId] always points to a pending completion callback,
     * even when the tail is empty or over the speech budget.
     */
    fun ttsStreamFlush() {
        if (!ttsStreamActive) return
        val tail = chunker.flush()
        if (tail.isNotBlank()) queueChunk(tail)
        ttsStreamActive = false // before the sentinel, so its completion ends the turn
        val utteranceId = nextUtteranceId()
        lastQueuedUtteranceId.set(utteranceId)
        if (!synthesizer.speak("\u200B", utteranceId, flush = false)) finishTurn("tts_unavailable")
        Log.i(TAG, "AIRI TTS_STREAM_TAIL chars=${tail.length} id=$utteranceId")
    }

    // ─────────────────────────────────────────────────────────────────────
    // TTS — STOP
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Stops TTS and VAD immediately. Does NOT fire onSpeakingDone —
     * callers (ChatScreen) handle state transitions directly.
     */
    fun stopSpeaking() {
        stopVad("stop_speaking")
        val wasSpeaking = synthesizer.isSpeaking
        silenceOutput()
        com.airi.assistant.core.analytics.ProofLogger.log("VOICE_STATE", "IDLE")
        com.airi.assistant.core.debug.RuntimeStore.update { copy(voiceState = "IDLE") }
        Log.i(TAG, "AIRI TTS_STOPPED wasSpeaking=$wasSpeaking")
    }

    private fun silenceOutput() {
        ttsStreamActive = false
        chunker.reset()
        lastQueuedUtteranceId.set(null)
        synthesizer.stop()
        abandonAudioFocus()
    }

    // ── AudioFocus helpers ─────────────────────────────────────────────────────

    private fun requestAudioFocus() {
        if (audioFocusHeld) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            audioManager.requestAudioFocus(audioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
        audioFocusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        Log.d(TAG, "AIRI AUDIO_FOCUS_REQUESTED granted=$audioFocusHeld")
    }

    private fun abandonAudioFocus() {
        if (!audioFocusHeld) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        audioFocusHeld = false
        Log.d(TAG, "AIRI AUDIO_FOCUS_ABANDONED")
    }

    fun isSpeaking(): Boolean = synthesizer.isSpeaking

    // ─────────────────────────────────────────────────────────────────────
    // FULL-DUPLEX VAD — internal
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Arms the VAD for the current TTS turn. Idempotent — no-op if already
     * armed. Called by speak() and ttsStreamAppend() on first flush.
     *
     * INTERRUPT HANDLER ORDERING (critical for audio-source exclusivity):
     *   1. thisEngine.stop()        — releases VOICE_COMMUNICATION AudioRecord SYNCHRONOUSLY
     *   2. vadEngineRef.set(null)   — prevent stale callbacks
     *   3. silenceOutput()          — halt TTS playback, release focus
     *   4. listener.onVadInterrupted() — caller opens VOICE_RECOGNITION (Vosk)
     *
     * VoskEngine can safely open its AudioRecord in step 4 because step 1
     * has ALREADY completed before this lambda returns.
     */
    private fun startVad() {
        if (vadArmed) return
        if (!synthesizer.isReady) return
        if (!permissionService.hasMicrophoneAccess()) {
            Log.i(TAG, "VAD not armed: RECORD_AUDIO permission is not granted")
            return
        }
        vadArmed = true
        vadInterruptFired.set(false)  // reset CAS gate for this turn

        // Stop any lingering engine from the previous turn (safety net).
        val old = vadEngineRef.getAndSet(null)
        old?.stop()
        VoiceCaptureArbiter.release(microphoneOwner)
        if (!VoiceCaptureArbiter.acquire(microphoneOwner, preemptExisting = true)) {
            vadArmed = false
            listener.onError("microphone_busy")
            return
        }

        Log.i(TAG, "AIRI VAD_ARMING")

        // Capture `thisEngine` for the identity check inside the callback.
        // The lambda below captures it by reference, and the reference is
        // assigned after construction (chicken-and-egg resolved by the local var).
        var thisEngine: FullDuplexVadEngine? = null

        val engine = FullDuplexVadEngine(
            context = context.applicationContext,
            onVoiceDetected = {
                // Called on Main thread by FullDuplexVadEngine.

                // ── Guard 1: CAS gate ───────────────────────────────────
                // Only the FIRST speech frame per turn proceeds.
                // Subsequent frames from the same voice burst are dropped.
                if (!vadInterruptFired.compareAndSet(false, true)) {
                    Log.w(TAG, "VAD_DOUBLE_INTERRUPT_DROPPED — CAS already fired")
                    return@FullDuplexVadEngine
                }

                // ── Guard 2: Engine identity check ──────────────────────
                // If stopVad() was called between detection and this callback
                // (natural TTS end racing against VAD), vadEngineRef will have
                // been cleared. compareAndSet fails → stale callback dropped.
                val me = thisEngine
                if (me == null || !vadEngineRef.compareAndSet(me, null)) {
                    Log.w(TAG, "VAD_STALE_CALLBACK_DROPPED — engine already replaced or cleared")
                    return@FullDuplexVadEngine
                }

                vadArmed = false
                Log.i(TAG, "AIRI VAD_INTERRUPT_EXECUTING")

                // ── Step 1: SYNCHRONOUS mic release ─────────────────────
                // me.stop() calls AudioRecord.stop() + release() synchronously
                // and returns. The VOICE_COMMUNICATION hardware path is free.
                // VoskEngine can now safely open VOICE_RECOGNITION.
                me.stop()
                VoiceCaptureArbiter.release(microphoneOwner)

                // ── Step 2: Stop TTS ────────────────────────────────────
                val wasSpeaking = synthesizer.isSpeaking
                silenceOutput()
                com.airi.assistant.core.analytics.ProofLogger.log("VOICE_STATE", "INTERRUPTING")
                com.airi.assistant.core.debug.RuntimeStore.update { copy(voiceState = "INTERRUPTING") }
                Log.i(TAG, "AIRI TTS_STOPPED_BY_VAD wasSpeaking=$wasSpeaking")

                // ── Step 3: Notify listener ─────────────────────────────
                // Mic is guaranteed free; the caller may open its recognizer.
                listener.onVadInterrupted()
            },
            onStopped = { reason ->
                // Called on Main when VAD exits without detection.
                // Clear engine reference and reset armed flag for next turn.
                val me = thisEngine
                if (me != null) vadEngineRef.compareAndSet(me, null)
                VoiceCaptureArbiter.release(microphoneOwner)
                vadArmed = false
                Log.i(TAG, "AIRI VAD_STOPPED_NO_INTERRUPT reason=$reason")
            }
        )

        thisEngine = engine
        vadEngineRef.set(engine)
        engine.start(vadScope)
    }

    /**
     * Stops and nullifies the current VAD engine. Idempotent.
     *
     * Sets [vadInterruptFired] to true FIRST so any in-flight detection
     * racing on the IO thread sees the CAS already consumed and drops.
     */
    private fun stopVad(reason: String) {
        vadInterruptFired.set(true)  // block any racing detection
        vadArmed = false
        val e = vadEngineRef.getAndSet(null) ?: return
        e.stop()
        VoiceCaptureArbiter.release(microphoneOwner)
        Log.i(TAG, "AIRI VAD_STOP reason=$reason")
    }

    /**
     * Public API called by ChatScreen at ALL manual stop-speaking sites
     * (mic tap, voice-chat tap, user typing, manual replay) to prevent
     * lingering VAD loops after TTS is externally interrupted.
     */
    fun stopVadIfRunning() {
        stopVad("external_stop")
    }

    // ─────────────────────────────────────────────────────────────────────
    // STOP ALL / DESTROY
    // ─────────────────────────────────────────────────────────────────────

    fun stopAll() {
        stopVad("stop_all")
        VoiceCaptureArbiter.release(microphoneOwner)
        silenceOutput()
    }

    fun destroy() {
        Log.d(TAG, "VoiceManager destroying...")
        mainHandler.removeCallbacksAndMessages(null)

        stopVad("destroy")
        vadScope.cancel()

        silenceOutput()
        synthesizer.shutdown()
        VoiceCaptureArbiter.unregisterPreemptionHandler(microphoneOwner)

        Log.i(TAG, "AIRI VOICE_MANAGER_DESTROYED")
    }

    // ─────────────────────────────────────────────────────────────────────
    // Utility
    // ─────────────────────────────────────────────────────────────────────

    private inline fun postToMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post { block() }
    }

    private companion object {
        const val TAG = "AIRI_VOICE"
    }
}
