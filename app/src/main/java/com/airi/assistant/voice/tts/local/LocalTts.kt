package com.airi.assistant.voice.tts.local

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** Process-wide owner of the local model: settings, download state and the one native engine. */
object LocalTts {
    sealed interface Download {
        object Idle : Download
        data class Running(val percent: Int) : Download
        data class Failed(val reason: String) : Download
    }

    private const val TAG = "AIRI_VOICE"
    private const val PREFS = "airi_local_tts"
    private const val KEY_ENABLED = "enabled"
    private val LANGUAGES = setOf("ar", "en", "es", "fr", "pt", "ko")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val state = MutableStateFlow<Download>(Download.Idle)
    val download: StateFlow<Download> = state

    private val engineLock = Any()
    private var engine: LocalTtsEngine? = null
    @Volatile private var loadFailed = false

    /** False when the app was built without the sherpa-onnx AAR. */
    val isSupported: Boolean get() = SherpaEngineProvider.AVAILABLE

    fun store(context: Context) =
        LocalTtsModelStore(File(context.applicationContext.filesDir, "local_tts"), SUPERTONIC_3)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) loadFailed = false else scope.launch { releaseEngine() }
    }

    fun isUsable(context: Context): Boolean =
        isSupported && !loadFailed && isEnabled(context) && store(context).isInstalled()

    @Synchronized
    fun startDownload(context: Context) {
        if (job?.isActive == true) return
        val store = store(context)
        val previous = job
        state.value = Download.Running(0)
        job = scope.launch {
            // A cancelled attempt may still be writing the partial file.
            previous?.join()
            try {
                store.install(coroutineContext) { done, total ->
                    state.value = Download.Running((done * 100 / total).toInt())
                }
                loadFailed = false
                state.value = Download.Idle
            } catch (e: CancellationException) {
                state.value = Download.Idle
                throw e
            } catch (e: IOException) {
                Log.w(TAG, "Local voice download failed: ${e.message}")
                state.value = Download.Failed(e.message ?: "io_error")
            }
        }
    }

    @Synchronized
    fun cancelDownload() {
        job?.cancel()
    }

    fun delete(context: Context) {
        val store = store(context)
        val running = job
        setEnabled(context, false)
        scope.launch {
            running?.cancel()
            running?.join()
            releaseEngine()
            store.delete()
            state.value = Download.Idle
        }
    }

    /** WAV bytes, or null so the caller falls back to the device voice. Blocking. */
    fun synthesize(context: Context, text: String, language: String, rate: Float): ByteArray? {
        if (language !in LANGUAGES || !isUsable(context)) return null
        synchronized(engineLock) {
            return try {
                val active = engine
                    ?: SherpaEngineProvider.create(store(context).modelDir).also { engine = it }
                val startedAt = System.nanoTime()
                val audio = active.generate(text, language, rate, 0)
                // Real-time factor below 1 means synthesis is faster than playback.
                val seconds = (System.nanoTime() - startedAt) / 1e9
                val spoken = audio.samples.size / audio.sampleRate.coerceAtLeast(1).toDouble()
                Log.i(TAG, "Local TTS lang=$language synth=${"%.2f".format(seconds)}s audio=${"%.2f".format(spoken)}s")
                if (audio.samples.isEmpty()) null else WavEncoder.encode(audio.samples, audio.sampleRate)
            } catch (e: Exception) {
                fail(e)
            } catch (e: LinkageError) {
                fail(e)
            } catch (e: OutOfMemoryError) {
                fail(e)
            }
        }
    }

    private fun fail(error: Throwable): ByteArray? {
        Log.w(TAG, "Local TTS failed: ${error.javaClass.simpleName}")
        loadFailed = true
        return null
    }

    /** Takes the synthesis lock so the native engine is never freed mid-generation. */
    private fun releaseEngine() {
        synchronized(engineLock) {
            engine?.release()
            engine = null
        }
    }
}
