package com.airi.assistant.tools

import android.content.Context
import com.airi.assistant.ai.ModelCatalog
import java.io.File

/** Model storage helpers; download lifecycle is exclusively owned by WorkManager. */
class ModelDownloadManager(private val context: Context) {
    private val defaultModelName = "qwen2.5-1.5b-q4_k_m.gguf"

    /** Same app-private directory for every downloader and model consumer. */
    fun getModelsDir(): File {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(baseDir, "models").apply { if (!exists()) mkdirs() }
    }

    fun getModelFile(): File = getFileForName(defaultModelName)

    fun isModelDownloaded(): Boolean = isFileDownloaded(defaultModelName)

    fun isFileDownloaded(fileName: String): Boolean {
        if (fileName != File(fileName).name || fileName.contains("..")) return false
        val file = getFileForName(fileName)
        val expected = ModelCatalog.entries.firstOrNull { it.fileName == fileName }?.sizeBytes ?: 0L
        return file.isFile && (expected <= 0L || file.length() == expected)
    }

    fun getFileForName(fileName: String): File {
        require(fileName == File(fileName).name && !fileName.contains("..")) { "Unsafe model filename" }
        return File(getModelsDir(), fileName)
    }

    /** Cancel a named WorkManager download; no process-local state is consulted. */
    fun cancelDownload(fileName: String) = ModelDownloadWorker.cancel(context, fileName)

}
