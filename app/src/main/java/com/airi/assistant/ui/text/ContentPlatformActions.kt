package com.airi.assistant.ui.text

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android platform effects used by adaptive assistant-content actions. */
object ContentPlatformActions {
    /** Writes to Clipboard and reports the actual platform outcome. */
    fun copyPlainText(context: Context, label: String, text: String): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val write = { clipboard.setPrimaryClip(ClipData.newPlainText(label, text)) }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching { write(); true }.getOrDefault(false)
        } else {
            val completed = CountDownLatch(1)
            var succeeded = false
            Handler(Looper.getMainLooper()).post {
                try {
                    write()
                    succeeded = true
                } catch (_: RuntimeException) {
                    succeeded = false
                } finally {
                    completed.countDown()
                }
            }
            val finished = runCatching { completed.await(2, TimeUnit.SECONDS) }.getOrDefault(false)
            return finished && succeeded
        }
    }

    fun createShareIntent(text: String): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }

    fun launchShare(context: Context, text: String, chooserTitle: String) {
        context.startActivity(Intent.createChooser(createShareIntent(text), chooserTitle))
    }

    /** Opens a local assistant link without granting write access or exposing raw file paths. */
    fun launchLocalLink(context: Context, link: AssistantLink): Boolean {
        val androidUri = Uri.parse(link.uri.toString())
        val uri = when (link.kind) {
            AssistantLink.Kind.LOCAL_CONTENT -> androidUri
            AssistantLink.Kind.LOCAL_FILE -> secureFileUri(context, androidUri) ?: return false
            else -> return false
        }
        val mime = context.contentResolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
            )
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            if (intent.resolveActivity(context.packageManager) == null) return false
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun secureFileUri(context: Context, uri: Uri): Uri? {
        val path = uri.path ?: return null
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        val roots = listOfNotNull(
            context.filesDir,
            context.cacheDir,
            context.getExternalFilesDir(null),
            context.externalCacheDir,
        ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        if (roots.none { file.path == it.path || file.path.startsWith(it.path + File.separator) }) return null
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
    }
}
