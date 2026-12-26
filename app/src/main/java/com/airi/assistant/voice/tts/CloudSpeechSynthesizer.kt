package com.airi.assistant.voice.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.airi.assistant.voice.VoiceLocalePolicy
import com.airi.assistant.voice.VoicePreferencesStore
import com.airi.assistant.voice.tts.local.LocalTts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

/**
 * Speaks through Azure when the user opted in, else through the downloaded local
 * model when enabled, and through the device engine otherwise or on failure. Items play strictly in queue order.
 * Public methods must be called on the main thread.
 */
class CloudSpeechSynthesizer(
    context: Context,
    private val callbacks: SpeechSynthesizer.Callbacks,
    private val onCloudFailure: (String) -> Unit = {}
) : SpeechSynthesizer {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client = AzureSpeechClient()

    private class Item(val text: String, val id: String, val audio: Deferred<ByteArray?>?)

    private val queue = ArrayDeque<Item>()
    private var worker: Job? = null
    private val fetchSlots = Semaphore(2)
    private var player: MediaPlayer? = null
    private var awaitedSystem: Pair<String, CompletableDeferred<Boolean>>? = null
    private var retryCloudAfterMs = 0L

    private val system = AndroidTtsSynthesizer(appContext, object : SpeechSynthesizer.Callbacks {
        override fun onUtteranceStart(utteranceId: String) = callbacks.onUtteranceStart(utteranceId)
        override fun onUtteranceDone(utteranceId: String) = systemFinished(utteranceId, true)
        override fun onUtteranceError(utteranceId: String) = systemFinished(utteranceId, false)
    })

    override val isReady: Boolean get() = system.isReady || cloudConfig() != null || LocalTts.isUsable(appContext)

    override val isSpeaking: Boolean get() = worker?.isActive == true || system.isSpeaking

    override fun speak(text: String, utteranceId: String, flush: Boolean): Boolean {
        if (flush) stop()
        val config = cloudConfig()
        // Plain device path when the cloud is off and nothing is queued ahead.
        val local = LocalTts.isUsable(appContext)
        if (config == null && !local && worker?.isActive != true) return system.speak(text, utteranceId, false)
        queue.addLast(Item(text, utteranceId, if (config != null || local) prefetch(config, text) else null))
        if (worker?.isActive != true) worker = scope.launch { drain() }
        return true
    }

    override fun stop() {
        worker?.cancel()
        worker = null
        queue.forEach { it.audio?.cancel() }
        queue.clear()
        awaitedSystem = null
        releasePlayer()
        system.stop()
    }

    override fun shutdown() {
        stop()
        scope.cancel()
        system.shutdown()
    }

    /** Lets an explicit user test retry immediately after a failure. */
    fun resetCooldown() {
        retryCloudAfterMs = 0L
    }

    private fun cloudConfig(): CloudVoiceSettings.Config? {
        if (SystemClock.elapsedRealtime() < retryCloudAfterMs) return null
        val config = CloudVoiceSettings.load(appContext)
        if (!config.enabled || !AzureSpeechRequest.isValidRegion(config.region)) return null
        if (CloudVoiceSettings.blockedByLocalOnly()) return null
        return config
    }

    private fun prefetch(config: CloudVoiceSettings.Config?, text: String): Deferred<ByteArray?>? {
        if (text.none { it.isLetterOrDigit() }) return null
        val language = VoiceLocalePolicy.speechLocaleFor(text, Locale.getDefault()).language
        return scope.async {
            val cloud = config?.let { fetchCloud(it, text, language) }
            cloud ?: withContext(Dispatchers.Default) {
                val rate = VoicePreferencesStore.current(appContext).rate
                LocalTts.synthesize(appContext, text, language, rate)
            }
        }
    }

    private suspend fun fetchCloud(config: CloudVoiceSettings.Config, text: String, language: String): ByteArray? {
        val voice = AzureSpeechRequest.voiceFor(language, config.arabicVoice) ?: return null
        return fetchSlots.withPermit {
            // An earlier chunk may have failed while this one was waiting.
            if (cloudConfig() == null) return@withPermit null
            val key = withContext(Dispatchers.IO) { CloudVoiceSettings.apiKey(appContext) }
                ?: return@withPermit null
            val prefs = VoicePreferencesStore.current(appContext)
            val ssml = AzureSpeechRequest.ssml(text, voice, prefs.pitch, prefs.rate)
            when (val result = client.synthesize(config.region, key, ssml)) {
                is AzureSpeechClient.Result.Audio -> result.bytes
                is AzureSpeechClient.Result.Failure -> {
                    Log.w(TAG, "Cloud TTS failed reason=${result.reason}; using fallback voice")
                    retryCloudAfterMs = SystemClock.elapsedRealtime() + COOLDOWN_MS
                    onCloudFailure(result.reason)
                    null
                }
            }
        }
    }

    private suspend fun drain() {
        while (queue.isNotEmpty()) {
            val item = queue.removeFirst()
            val audio = item.audio?.let { withTimeoutOrNull(SYNTHESIS_TIMEOUT_MS) { it.await() } }
            // The silent turn-end sentinel needs no engine.
            val ok = when {
                item.text.none { it.isLetterOrDigit() } -> true
                audio != null && play(audio, item.id) -> true
                else -> speakOnDevice(item)
            }
            // Post so this worker is no longer mid-step if the callback calls stop().
            main.post {
                if (ok) callbacks.onUtteranceDone(item.id) else callbacks.onUtteranceError(item.id)
            }
        }
    }

    private suspend fun speakOnDevice(item: Item): Boolean {
        val done = CompletableDeferred<Boolean>()
        awaitedSystem = item.id to done
        if (!system.speak(item.text, item.id, false)) return false
        return withTimeoutOrNull(DEVICE_TIMEOUT_MS) { done.await() } ?: false
    }

    private fun systemFinished(id: String, ok: Boolean) {
        main.post {
            val awaited = awaitedSystem
            if (awaited?.first == id) {
                awaitedSystem = null
                awaited.second.complete(ok)
            } else if (ok) {
                callbacks.onUtteranceDone(id)
            } else {
                callbacks.onUtteranceError(id)
            }
        }
    }

    private suspend fun play(audio: ByteArray, id: String): Boolean {
        var file: File? = null
        return try {
            val target = withContext(Dispatchers.IO) {
                File.createTempFile("airi_tts_", ".audio", appContext.cacheDir).also {
                    file = it
                    it.writeBytes(audio)
                }
            }
            val finished = CompletableDeferred<Boolean>()
            val mediaPlayer = MediaPlayer()
            player = mediaPlayer
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mediaPlayer.setOnCompletionListener { finished.complete(true) }
            mediaPlayer.setOnErrorListener { _, _, _ -> finished.complete(false); true }
            mediaPlayer.setDataSource(target.absolutePath)
            mediaPlayer.prepare()
            mediaPlayer.start()
            callbacks.onUtteranceStart(id)
            finished.await()
        } catch (e: CancellationException) {
            // It extends IllegalStateException; stop() must not turn into a device fallback.
            throw e
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Audio playback failed: ${e.javaClass.simpleName}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Audio playback failed: ${e.javaClass.simpleName}")
            false
        } finally {
            releasePlayer()
            file?.delete()
        }
    }

    private fun releasePlayer() {
        player?.release()
        player = null
    }

    private companion object {
        const val TAG = "AIRI_VOICE"
        const val COOLDOWN_MS = 60_000L
        const val DEVICE_TIMEOUT_MS = 90_000L
        const val SYNTHESIS_TIMEOUT_MS = 30_000L
    }
}
