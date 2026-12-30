package com.airi.assistant.voice

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Built-in wake-word detector. Like other phone assistants, a small listener that ships inside the
 * app only spots the phrase; the conversation that follows uses whichever model is active. The
 * build puts the listener's data in the APK, so the person downloads nothing.
 */
object VoskWakeEngine {
    private const val ASSET_DIR = "wake"
    private const val ASSET_NAME = "wake-en.zip"
    const val SAMPLE_RATE = 16_000

    /** "Airi" is not an English dictionary word; "airy" sounds the same. */
    val PHRASES = listOf("ok airy", "okay airy", "hey airy")
    val GRAMMAR: String = PHRASES.plus("[unk]").joinToString(",", "[", "]") { "\"$it\"" }

    /** False only for a build made without the detector. */
    fun isBundled(context: Context): Boolean =
        runCatching { context.assets.list(ASSET_DIR)?.contains(ASSET_NAME) == true }.getOrDefault(false)

    /** Unpacks the detector on first use, apart from the dictation models. Call off the main thread. */
    @Synchronized
    fun prepare(context: Context): File {
        val app = context.applicationContext
        val ready = File(app.noBackupFilesDir, "wake_model")
        if (File(ready, "am").isDirectory && File(ready, "conf").isDirectory) return ready
        val staging = File(app.noBackupFilesDir, "wake_model.tmp")
        staging.deleteRecursively()
        ready.deleteRecursively()
        ZipInputStream(app.assets.open("$ASSET_DIR/$ASSET_NAME").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // The archive wraps everything in one folder named after the model.
                val relative = entry.name.substringAfter('/', "")
                if (relative.isEmpty()) continue
                val out = File(staging, relative)
                require(out.canonicalPath.startsWith(staging.canonicalPath + File.separator)) { "Unsafe zip entry" }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
            }
        }
        check(staging.renameTo(ready)) { "Could not install the wake-word detector" }
        return ready
    }

    /** Reads a Vosk final result that was produced with word details. */
    fun isWake(resultJson: String, sensitivity: Float): Boolean {
        val words = runCatching { JSONObject(resultJson).optJSONArray("result") }.getOrNull() ?: return false
        return matches(
            (0 until words.length()).map {
                val word = words.getJSONObject(it)
                word.optString("word") to word.optDouble("conf", 0.0).toFloat()
            },
            sensitivity,
        )
    }

    /** True when the words contain a whole wake phrase, each word heard confidently enough. */
    fun matches(words: List<Pair<String, Float>>, sensitivity: Float): Boolean {
        val required = minConfidence(sensitivity)
        return PHRASES.any { phrase ->
            val expected = phrase.split(' ')
            words.windowed(expected.size).any { heard ->
                heard.map { it.first } == expected && heard.all { it.second >= required }
            }
        }
    }

    fun minConfidence(sensitivity: Float): Float {
        val range = WakeWordSensitivityPolicy.MAX - WakeWordSensitivityPolicy.MIN
        val normalized = (WakeWordSensitivityPolicy.clamp(sensitivity) - WakeWordSensitivityPolicy.MIN) / range
        return 0.95f - normalized * 0.45f
    }
}
