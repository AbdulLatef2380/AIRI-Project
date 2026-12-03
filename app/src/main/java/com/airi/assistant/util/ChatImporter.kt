package com.airi.assistant.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.airi.assistant.memory.entity.ChatMessagePartsCodec
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException

/**
 * Imports a chat JSON file (in the same shape produced by [ChatExporter]) into a list of
 * (role, content) pairs. The caller (ChatViewModel.importChatJson) is responsible for
 * persisting them into the active session via MemoryManager so they appear in the UI.
 *
 * Accepted shapes:
 *   1. Bare array:        [ { "role": "...", "content": "..." }, ... ]
 *   2. Wrapped object:    { "messages": [ ... ] }
 * Unknown roles default to "user". Blank content is retained only when a valid attachment
 * manifest or structured message-parts document is present.
 */
object ChatImporter {
    private const val TAG = "AIRI_STORAGE"

    data class ImportedMessage(
        val role: String,
        val content: String,
        val attachmentJson: String? = null,
        val partsJson: String? = null,
    )

    fun createImportIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "*/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun importFromUri(context: Context, uri: Uri): List<ImportedMessage> {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IOException("Cannot open import URI for reading")

            val parsed = parse(raw)
            Log.i(TAG, "IMPORT_SUCCESS uri=$uri count=${parsed.size}")
            com.airi.assistant.domain.verification.VerificationTracker.recordCheck(
                "IMPORT", true, "uri=$uri count=${parsed.size}"
            )
            parsed
        } catch (e: Exception) {
            Log.e(TAG, "IMPORT_FAILED reason=${e.message}", e)
            com.airi.assistant.domain.verification.VerificationTracker.recordCheck(
                "IMPORT", false, e.message ?: "unknown"
            )
            emptyList()
        }
    }

    internal fun parse(raw: String): List<ImportedMessage> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        val root = JsonParser.parseString(trimmed)
        val elements: List<JsonElement> = when {
            root.isJsonArray -> root.asJsonArray.toList()
            root.isJsonObject -> {
                val obj = root.asJsonObject
                when {
                    obj.get("messages")?.isJsonArray == true -> obj.getAsJsonArray("messages").toList()
                    obj.get("chat")?.isJsonArray == true -> obj.getAsJsonArray("chat").toList()
                    obj.get("sessions")?.isJsonArray == true -> obj.getAsJsonArray("sessions").flatMap { session ->
                        session.takeIf { it.isJsonObject }?.asJsonObject?.get("messages")
                            ?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
                    }
                    else -> throw IOException("JSON object missing 'messages' / 'chat' / 'sessions' array")
                }
            }
            else -> throw IOException("Unrecognised JSON shape (must start with [ or {)")
        }

        val out = mutableListOf<ImportedMessage>()
        for (element in elements) {
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val role = (item.stringValue("role").ifBlank { "user" }).lowercase()
            val content = item.stringValue("content").ifBlank { item.stringValue("text") }
            val attachmentJson = item.stringValue("attachmentJson")
                .takeIf(::isValidAttachmentManifest)
            val partsJson = item.stringValue("partsJson")
                .takeIf { candidate -> candidate.isNotBlank() && runCatching { ChatMessagePartsCodec.decode(candidate) }.getOrDefault(emptyList()).isNotEmpty() }
            if (content.isBlank() && attachmentJson == null && partsJson == null) continue
            val normalisedRole = if (role == "assistant" || role == "ai" || role == "model") "assistant" else "user"
            out.add(
                ImportedMessage(
                    role = normalisedRole,
                    content = content,
                    attachmentJson = attachmentJson,
                    partsJson = partsJson,
                )
            )
        }
        return out
    }

    private fun isValidAttachmentManifest(candidate: String): Boolean = runCatching {
        val entries = JsonParser.parseString(candidate).asJsonArray
        entries.size() > 0 && entries.all { element ->
            val entry = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@all false
            val fileName = entry.stringValue("file_name")
            fileName.isNotBlank() && fileName != "." && fileName != ".." &&
                '/' !in fileName && '\\' !in fileName && java.io.File(fileName).name == fileName
        }
    }.getOrDefault(false)

    private fun JsonObject.stringValue(name: String): String = get(name)
        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString.orEmpty()
}
