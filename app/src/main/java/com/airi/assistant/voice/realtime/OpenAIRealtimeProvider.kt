package com.airi.assistant.voice.realtime

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OpenAIRealtimeProvider — production RealtimeVoiceProvider for OpenAI Realtime API.
 *
 * ─────────────────────────────────────────────────────────────────────────────
 * PROTOCOL (OpenAI Realtime API, GA)
 * ─────────────────────────────────────────────────────────────────────────────
 *
 *   Endpoint: wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1
 *   Auth:     Authorization: Bearer {API_KEY}
 *
 *   Client events sent:
 *     session.update              — configure voice, instructions, VAD, modalities
 *     input_audio_buffer.append  — stream PCM-16 base64 chunks
 *     input_audio_buffer.commit  — signal end of user turn (commitAudioTurn)
 *     response.create            — trigger model response
 *     response.cancel            — interrupt model output (barge-in)
 *
 *   Server events received:
 *     session.created                    — ready
 *     response.output_audio.delta       — audio chunk (base64 PCM-16)
 *     response.output_audio_transcript.delta — rolling transcript
 *     response.output_text.delta        — text response delta
 *     response.output_audio.done        — audio stream complete
 *     response.done                     — full turn complete
 *     error                             — error
 *
 * ─────────────────────────────────────────────────────────────────────────────
 * AUDIO FORMAT
 * ─────────────────────────────────────────────────────────────────────────────
 *
 *   Input:  PCM-16, 24kHz mono  (OpenAI requires 24kHz input)
 *   Output: PCM-16, 24kHz mono
 *
 *   Note: Vosk/FullDuplexVadEngine produces 16kHz. Resample before sending
 *   when using server VAD mode, or use client VAD (local) which is format-flexible.
 *
 * ─────────────────────────────────────────────────────────────────────────────
 * USAGE
 * ─────────────────────────────────────────────────────────────────────────────
 *
 *   val provider = OpenAIRealtimeProvider()
 *   provider.connect(systemPrompt = "You are AIRI...", apiKey = "sk-...", voiceId = "nova")
 *   liveVoiceService.binder.setRealtimeProvider(provider)
 */
class OpenAIRealtimeProvider(
    private val modelId:  String  = "gpt-realtime-2.1",
    private val vadMode:  VadMode = VadMode.SERVER
) : RealtimeVoiceProvider {

    private val TAG = "OpenAIRealtimeProvider"

    enum class VadMode { SERVER, NONE }

    /** API key stored at provider selection time; used by LiveVoiceService.restoreProviderPreference(). */
    var storedApiKey: String = ""

    // ── Interface properties ───────────────────────────────────────────────────

    override val name: String = "OpenAI Realtime ($modelId)"
    override val endpointDescription: String =
        "wss://api.openai.com/v1/realtime?model=$modelId"
    override val supportsBidirectionalStreaming: Boolean = true
    override val inputSampleRateHz: Int = 24_000
    override val outputSampleRateHz: Int = 24_000
    override val expectedLatencyMs: IntRange = 200..500

    // ── Channels → hot Flows ──────────────────────────────────────────────────

    private val audioOutChannel     = Channel<ShortArray>(capacity = Channel.UNLIMITED)
    private val transcriptChannel   = Channel<String>(capacity = Channel.UNLIMITED)
    private val responseTextChannel = Channel<String>(capacity = Channel.UNLIMITED)

    override val audioResponseFlow: Flow<ShortArray> = audioOutChannel.receiveAsFlow()
    override val transcriptFlow:    Flow<String>     = transcriptChannel.receiveAsFlow()
    override val responseTextFlow:  Flow<String>     = responseTextChannel.receiveAsFlow()
    private val turnChannel = Channel<RealtimeVoiceProvider.TurnEvent>(Channel.UNLIMITED)
    override val turnEvents = turnChannel.receiveAsFlow()

    // ── Connection state ──────────────────────────────────────────────────────

    private val _connected = AtomicBoolean(false)
    override val isConnected: Boolean get() = _connected.get()

    /** Extended: live StateFlow of connection phase for observability. */
    private val _phase = MutableStateFlow(Phase.DISCONNECTED)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    /** Extended: round-trip latency from connect() call to session.created. */
    @Volatile var connectLatencyMs: Long = 0L
        private set

    enum class Phase { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

    // ── Internal ───────────────────────────────────────────────────────────────

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var webSocket: WebSocket? = null
    private var connectTimeMs: Long = 0L
    @Volatile private var connectResult: CompletableDeferred<RealtimeVoiceProvider.ConnectResult>? = null

    // Stored at connect() for use in session.update
    @Volatile private var sessionInstructions: String = ""
    @Volatile private var sessionVoice:        String = "marin"

    private val httpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Audit 10.7: without pings a half-open socket (network switch, NAT) is never detected.
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    // Reconnect state (audit 10.7). The key stays in memory only for the life of the session.
    @Volatile private var userDisconnected = false
    @Volatile private var sessionApiKey: String = ""
    private var reconnectJob: kotlinx.coroutines.Job? = null

    // ─────────────────────────────────────────────────────────────────────────
    // Session lifecycle
    // ─────────────────────────────────────────────────────────────────────────

    override suspend fun connect(
        systemPrompt: String,
        apiKey:       String,
        voiceId:      String
    ): RealtimeVoiceProvider.ConnectResult {
        if (_connected.get()) return RealtimeVoiceProvider.ConnectResult.Success
        userDisconnected = false
        sessionApiKey = apiKey
        _phase.value = Phase.CONNECTING
        val ready = CompletableDeferred<RealtimeVoiceProvider.ConnectResult>()
        connectResult = ready
        sessionInstructions = systemPrompt
        // A new connection starts with an empty conversation.
        screenItemId = null
        sessionVoice        = voiceId.ifBlank { "marin" }

        val request = Request.Builder()
            .url("wss://api.openai.com/v1/realtime?model=$modelId")
            .header("Authorization", "Bearer $apiKey")
            .build()

        connectTimeMs = System.currentTimeMillis()

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: okhttp3.Response) {
                webSocket = ws
                _connected.set(true)
                _phase.value = Phase.CONNECTED
                Log.i(TAG, "AIRI OPENAI_REALTIME_CONNECTED latency=${System.currentTimeMillis() - connectTimeMs}ms")
                sendSessionUpdate(ws)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerEvent(text)
                when (runCatching { JSONObject(text).optString("type") }.getOrNull()) {
                    "session.updated" -> ready.complete(RealtimeVoiceProvider.ConnectResult.Success)
                    "error" -> ready.complete(RealtimeVoiceProvider.ConnectResult.Failure("session_rejected"))
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: okhttp3.Response?) {
                // Audit 10.7: a late failure of an older socket must not flip the new session to ERROR.
                if (webSocket != null && webSocket !== ws) return
                val wasConnected = _connected.get()
                val code = response?.code ?: -1
                val msg  = response?.let { "HTTP $code" } ?: (t.message ?: "Unknown")
                Log.e(TAG, "WebSocket failure: $msg")
                _connected.set(false)
                _phase.value = Phase.ERROR
                ready.complete(RealtimeVoiceProvider.ConnectResult.Failure(msg, code))
                if (wasConnected) scheduleReconnect()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (webSocket != null && webSocket !== ws) return
                Log.i(TAG, "WebSocket closed: $code $reason")
                val wasConnected = _connected.get()
                _connected.set(false)
                _phase.value = Phase.DISCONNECTED
                ready.complete(RealtimeVoiceProvider.ConnectResult.Failure("WebSocket closed: $code $reason", code))
                if (wasConnected && !userDisconnected) scheduleReconnect()
            }
        }

        webSocket = httpClient.newWebSocket(request, listener)
        return withTimeoutOrNull(15_000L) { ready.await() }
            ?: RealtimeVoiceProvider.ConnectResult.Failure("Timed out waiting for OpenAI Realtime connection")
    }

    /** Exponential backoff reconnect after a connection that had been established was lost. */
    private fun scheduleReconnect() {
        if (userDisconnected || sessionApiKey.isBlank()) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            for (attempt in 1..ReconnectBackoff.MAX_ATTEMPTS) {
                if (userDisconnected) return@launch
                _phase.value = Phase.CONNECTING
                kotlinx.coroutines.delay(ReconnectBackoff.delayMs(attempt, jitterMs = (0L..500L).random()))
                if (userDisconnected) return@launch
                val result = connect(sessionInstructions, sessionApiKey, sessionVoice)
                if (result is RealtimeVoiceProvider.ConnectResult.Success) {
                    Log.i(TAG, "AIRI OPENAI_REALTIME_RECONNECTED attempt=$attempt")
                    return@launch
                }
            }
            Log.w(TAG, "AIRI OPENAI_REALTIME_RECONNECT_GAVE_UP")
            _phase.value = Phase.ERROR
        }
    }

    override suspend fun disconnect() {
        userDisconnected = true
        reconnectJob?.cancel()
        reconnectJob = null
        sessionApiKey = ""
        webSocket?.close(1000, "AIRI disconnect")
        webSocket = null
        connectResult?.complete(RealtimeVoiceProvider.ConnectResult.Failure("Disconnected"))
        connectResult = null
        _connected.set(false)
        _phase.value = Phase.DISCONNECTED
        Log.i(TAG, "OpenAI Realtime disconnected")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Audio I/O
    // ─────────────────────────────────────────────────────────────────────────

    override val supportsScreenInput: Boolean get() = true

    private var screenItemCount = 0
    @Volatile private var screenItemId: String? = null

    override suspend fun sendScreenFrame(jpeg: ByteArray): Boolean {
        val ws = webSocket ?: return false
        if (!_connected.get()) return false
        val id = "airi_screen_${++screenItemCount}"
        val picture = JSONObject().put("type", "input_image").put(
            "image_url",
            "data:image/jpeg;base64," + android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP),
        )
        val item = JSONObject().put("id", id).put("type", "message").put("role", "user")
            .put("content", JSONArray().put(picture))
        // No response.create: a picture is context, the person's voice starts the reply.
        if (!ws.send(JSONObject().put("type", "conversation.item.create").put("item", item).toString())) return false
        // Old pictures would be billed again on every reply.
        screenItemId?.let {
            ws.send(JSONObject().put("type", "conversation.item.delete").put("item_id", it).toString())
        }
        screenItemId = id
        return true
    }

    override suspend fun sendAudioChunk(pcm16: ShortArray) {
        val ws = webSocket ?: return
        if (!_connected.get()) return
        val bytes = shortsToBytes(pcm16)
        val b64   = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        ws.send(JSONObject().apply {
            put("type",  "input_audio_buffer.append")
            put("audio", b64)
        }.toString())
    }

    /**
     * Commit the audio buffer and trigger a response.
     * In SERVER VAD mode this is typically automatic — call for NONE VAD mode.
     */
    override suspend fun commitAudioTurn() {
        val ws = webSocket ?: return
        ws.send(JSONObject().put("type", "input_audio_buffer.commit").toString())
        ws.send(JSONObject().put("type", "response.create").toString())
    }

    override suspend fun interrupt() {
        webSocket?.send(JSONObject().apply {
            put("type",     "response.cancel")
            put("event_id", "cancel_${UUID.randomUUID()}")
        }.toString())
        Log.d(TAG, "OPENAI_REALTIME_INTERRUPT sent")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal — session setup
    // ─────────────────────────────────────────────────────────────────────────

    private fun sendSessionUpdate(ws: WebSocket) {
        val pcm = JSONObject().put("type", "audio/pcm").put("rate", 24_000)
        val input = JSONObject().put("format", pcm).put(
            "turn_detection",
            if (vadMode == VadMode.SERVER) {
                JSONObject().put("type", "semantic_vad").put("interrupt_response", true)
            } else {
                JSONObject.NULL
            }
        )
        input.put("transcription", JSONObject().put("model", "gpt-4o-mini-transcribe"))
        val output = JSONObject().put("format", pcm).put("voice", sessionVoice)
        val session = JSONObject()
            .put("type", "realtime")
            .put("output_modalities", JSONArray().put("audio"))
            .put("audio", JSONObject().put("input", input).put("output", output))
        if (sessionInstructions.isNotBlank()) session.put("instructions", sessionInstructions)
        ws.send(JSONObject().put("type", "session.update").put("session", session).toString())
        Log.d(TAG, "OpenAI Realtime session.update sent voice=$sessionVoice vad=$vadMode")
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal — server event handling
    // ─────────────────────────────────────────────────────────────────────────

    private fun handleServerEvent(text: String) {
        try {
            val json      = JSONObject(text)
            val eventType = json.optString("type")
            when (eventType) {
                "session.created" -> {
                    connectLatencyMs = System.currentTimeMillis() - connectTimeMs
                    Log.i(TAG, "OpenAI Realtime session created latency=${connectLatencyMs}ms")
                }
                "response.output_audio.delta" -> {
                    val b64 = json.optString("delta")
                    if (b64.isNotBlank()) {
                        val bytes = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                        audioOutChannel.trySend(bytesToShorts(bytes))
                    }
                }
                "response.output_audio_transcript.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) responseTextChannel.trySend(delta)
                }
                "response.output_text.delta" -> {
                    val delta = json.optString("delta")
                    if (delta.isNotEmpty()) responseTextChannel.trySend(delta)
                }
                "response.output_audio.done" -> Log.d(TAG, "OPENAI_AUDIO_DONE")
                "conversation.item.input_audio_transcription.completed" -> {
                    val said = json.optString("transcript")
                    if (said.isNotBlank()) transcriptChannel.trySend("$said ")
                }
                "response.done"       -> turnChannel.trySend(RealtimeVoiceProvider.TurnEvent.DONE)
                "input_audio_buffer.speech_started" -> {
                    // Audio arrives faster than it plays: drop what is still queued.
                    while (audioOutChannel.tryReceive().isSuccess) Unit
                    turnChannel.trySend(RealtimeVoiceProvider.TurnEvent.INTERRUPTED)
                }
                "error" -> {
                    val errObj = json.optJSONObject("error")
                    val msg    = errObj?.optString("message") ?: "Unknown error"
                    val code   = errObj?.optString("code") ?: ""
                    Log.e(TAG, "Realtime API error code=$code: $msg")
                    if (code == "session_expired") {
                        _connected.set(false)
                        _phase.value = Phase.ERROR
                    }
                }
                else -> Log.v(TAG, "Unhandled event: $eventType")
            }
        } catch (e: Exception) {
            Log.e(TAG, "handleServerEvent error: ${e.message}")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Conversion helpers
    // ─────────────────────────────────────────────────────────────────────────

    private fun shortsToBytes(pcm: ShortArray): ByteArray {
        val bytes = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            bytes[i * 2]     = (pcm[i].toInt() and 0xFF).toByte()
            bytes[i * 2 + 1] = ((pcm[i].toInt() shr 8) and 0xFF).toByte()
        }
        return bytes
    }

    private fun bytesToShorts(bytes: ByteArray): ShortArray {
        val shorts = ShortArray(bytes.size / 2)
        for (i in shorts.indices) {
            shorts[i] = ((bytes[i * 2 + 1].toInt() shl 8) or (bytes[i * 2].toInt() and 0xFF)).toShort()
        }
        return shorts
    }

    /** Clean up — call when the provider is no longer needed. */
    fun destroy() {
        scope.cancel()
        webSocket?.cancel()
        webSocket = null
        audioOutChannel.close()
        transcriptChannel.close()
        responseTextChannel.close()
        Log.i(TAG, "OpenAIRealtimeProvider destroyed")
    }
}
