package com.airi.assistant.attachments

import android.content.Context
import android.net.Uri
import com.airi.assistant.workspace.ArtifactManager
import org.json.JSONObject

/** Common request boundary for every artifact-producing tool. */
data class ArtifactGenerationRequest(
    val toolName: String,
    val sessionId: String,
    val args: Map<String, String>,
    val runId: String? = null,
    val traceId: String? = null,
    val taskId: String? = null,
    val stepId: String? = null,
    /** Durable task run that owns [stepId]. Distinct from [runId], the AgentLoop execution id. */
    val taskRunId: String? = null,
)

/** Durable ownership identity; incomplete triples are deliberately not persisted. */
data class ArtifactExecutionContext(
    val taskId: String,
    val runId: String,
    val stepId: String,
)

/**
 * Provider-neutral artifact result. `verified` means on-disk integrity was
 * checked; delivery is reported independently and is never inferred from it.
 */
data class ArtifactGenerationOutput(
    val artifactId: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val sha256: String,
    val previewUri: String,
    val downloadUri: String?,
    val provenance: String,
    val runId: String?,
    val traceId: String?,
    val verified: Boolean,
    val deliveryState: DeliveryState,
    /** Human-readable format verdict (e.g. "pptx verified"); empty for media artifacts. */
    val verification: String = "",
    /** Provider/processing notice for media artifacts. */
    val notice: String? = null,
    /** Set only after the artifact was linked to exactly this task/run/step. */
    val owner: ArtifactExecutionContext? = null,
) {
    enum class DeliveryState { OPENABLE_ONLY, OPEN_AND_SHAREABLE }

    fun structured(): String = JSONObject().apply {
        put("artifactId", artifactId)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("size", size)
        put("sha256", sha256)
        put("preview", previewUri)
        put("download", downloadUri ?: JSONObject.NULL)
        put("provenance", provenance)
        put("runId", runId ?: JSONObject.NULL)
        put("taskId", owner?.taskId ?: JSONObject.NULL)
        put("taskRunId", owner?.runId ?: JSONObject.NULL)
        put("stepId", owner?.stepId ?: JSONObject.NULL)
        put("traceId", traceId ?: JSONObject.NULL)
        put("verified", verified)
        put("deliveryState", deliveryState.name.lowercase())
        // The download URI is a local FileProvider grant, never a public link.
        put("shareState", if (downloadUri == null) "unavailable" else "local_share_available")
        put("verification", verification)
        put("notice", notice ?: JSONObject.NULL)
        put("artifactScope", "local_workspace")
        put("publicationState", "not_published")
    }.toString()
}

/**
 * Single artifact-generation façade. Individual generators remain separate;
 * this class owns the shared request, verification, delivery and provenance
 * contract used by ToolDispatcher.
 */
interface ArtifactGenerationRuntime {
    suspend fun generate(request: ArtifactGenerationRequest): ArtifactGenerationOutput
}

class DefaultArtifactGenerationRuntime(
    private val context: Context,
    private val artifactManager: ArtifactManager,
) : ArtifactGenerationRuntime {
    override suspend fun generate(request: ArtifactGenerationRequest): ArtifactGenerationOutput {
        val args = request.args
        val filename = args["filename"]?.trim()?.takeIf { it.isNotBlank() }
        val run = request.runId
        val trace = request.traceId
        val executionContext = request.taskId?.takeIf { it.isNotBlank() }?.let { task ->
            val runId = request.taskRunId
            val stepId = request.stepId
            if (!runId.isNullOrBlank() && !stepId.isNullOrBlank()) ArtifactExecutionContext(task, runId, stepId) else null
        }
        val result: Any = when (request.toolName) {
            "generate_presentation" -> GeneratedArtifactService(artifactManager).generatePresentation(
                request.sessionId, filename ?: GeneratedArtifactService.DEFAULT_PRESENTATION_FILE, args.getValue("content"), run, trace,
            )
            "generate_document" -> GeneratedArtifactService(artifactManager).generateDocument(
                request.sessionId, filename ?: "airi-document.md", args.getValue("content"), runId = run, traceId = trace,
            )
            "generate_text_artifact" -> GeneratedArtifactService(artifactManager).generateTextArtifact(
                request.sessionId, filename ?: "airi-artifact.txt", args.getValue("content"), run, trace,
            )
            "generate_spreadsheet" -> GeneratedArtifactService(artifactManager).generateSpreadsheet(
                request.sessionId, filename ?: "airi-spreadsheet.xlsx", args.getValue("content"), run, trace,
            )
            "generate_pdf" -> GeneratedArtifactService(artifactManager).generatePdf(
                request.sessionId, filename ?: "airi-report.pdf", args.getValue("content"), run, trace,
            )
            "generate_website" -> GeneratedArtifactService(artifactManager).generateWebsite(
                request.sessionId, filename ?: "airi-website.html", args.getValue("content"), run, trace,
            )
            "generate_app" -> GeneratedArtifactService(artifactManager).generateApp(
                request.sessionId, filename ?: "airi-app-source.zip", args.getValue("content"), run, trace,
            )
            "compress_files" -> GeneratedArtifactService(artifactManager).compressFiles(
                request.sessionId,
                args.getValue("artifact_ids").split(',').map(String::trim).filter(String::isNotBlank),
                filename ?: "airi-artifacts.zip",
                run,
                trace,
                attachment = { AttachmentReference.resolve(it, context.filesDir) },
            )
            "process_image", "generate_image" -> MediaArtifactService(context, artifactManager).processImage(
                request.sessionId,
                mediaSource(args.getValue("uri")),
                filename ?: "airi-image.jpg",
                runId = run,
                traceId = trace,
            )
            "generate_image_from_prompt" -> MediaArtifactService(context, artifactManager).generateImageFromPrompt(
                request.sessionId, args.getValue("prompt"),
                width = when (args["aspect_ratio"]) { "16:9" -> 1536; "9:16" -> 864; else -> 1024 },
                height = when (args["aspect_ratio"]) { "16:9" -> 864; "9:16" -> 1536; else -> 1024 },
                outputName = filename ?: "airi-generated-image.jpg", runId = run, traceId = trace,
            )
            "generate_music_from_prompt" -> MediaArtifactService(context, artifactManager).generateMusicFromPrompt(
                request.sessionId, args.getValue("prompt"), filename ?: "airi-generated-music.mp3", run, trace,
            )
            "generate_video_from_prompt" -> MediaArtifactService(context, artifactManager).generateVideoFromPrompt(
                request.sessionId,
                args.getValue("prompt"),
                filename ?: "airi-generated-video.mp4",
                args["duration_seconds"]?.toIntOrNull() ?: 5,
                args["aspect_ratio"] ?: "16:9",
                run,
                trace,
            )
            "process_audio", "generate_audio" -> MediaArtifactService(context, artifactManager).processAudio(
                request.sessionId, mediaSource(args.getValue("uri")), filename ?: "airi-audio.m4a",
                startMs = secondsToMs(args["start_seconds"]) ?: 0L, endMs = secondsToMs(args["end_seconds"]),
                runId = run, traceId = trace,
            )
            "process_video", "generate_video" -> MediaArtifactService(context, artifactManager).processVideo(
                request.sessionId, mediaSource(args.getValue("uri")), filename ?: "airi-video.mp4",
                startMs = secondsToMs(args["start_seconds"]) ?: 0L, endMs = secondsToMs(args["end_seconds"]),
                runId = run, traceId = trace,
            )
            else -> throw IllegalArgumentException("Unsupported artifact generation tool")
        }

        val output = when (result) {
            is GeneratedArtifactService.GeneratedArtifactLink -> ArtifactGenerationOutput(
                artifactId = result.artifactId,
                fileName = result.fileName,
                mimeType = result.mimeType,
                size = result.size,
                sha256 = result.sha256,
                previewUri = result.link,
                downloadUri = result.downloadUri,
                provenance = result.provenance,
                runId = result.runId,
                traceId = result.traceId,
                // Integrity AND structural format verification, computed by GeneratedArtifactService.
                verified = result.verified,
                deliveryState = if (result.downloadUri == null) ArtifactGenerationOutput.DeliveryState.OPENABLE_ONLY else ArtifactGenerationOutput.DeliveryState.OPEN_AND_SHAREABLE,
                verification = result.verification,
            )
            is MediaArtifactService.MediaArtifactLink -> ArtifactGenerationOutput(
                artifactId = result.artifactId,
                fileName = result.fileName,
                mimeType = result.mimeType,
                size = result.size,
                sha256 = result.sha256,
                previewUri = result.link,
                downloadUri = result.downloadUri,
provenance = result.notice?.takeIf { it.isNotBlank() } ?: "generated_media",
                runId = result.runId,
                traceId = result.traceId,
                verified = true,
                deliveryState = if (result.downloadUri == null) ArtifactGenerationOutput.DeliveryState.OPENABLE_ONLY else ArtifactGenerationOutput.DeliveryState.OPEN_AND_SHAREABLE,
                notice = result.notice,
            )
            else -> error("Unsupported artifact result")
        }
        check(output.artifactId.isNotBlank() && output.previewUri.isNotBlank()) { "Artifact result is missing its canonical identity" }
        // A file that cannot be verified or linked is removed: success is never reported for an orphan.
        var accepted = false
        try {
            val physicallyVerified = artifactManager.verifyArtifact(output.artifactId)
            check(physicallyVerified) { "Artifact was not verified on disk" }
            if (executionContext != null) {
                val linked = artifactManager.bindExecution(
                    artifactId = output.artifactId,
                    taskId = executionContext.taskId,
                    taskRunId = executionContext.runId,
                    stepId = executionContext.stepId,
                    sourceExecutionId = run,
                )
                check(linked) { "Artifact could not be linked to its task step" }
            }
            accepted = true
            // `verified` is never a constant: it is the generator's format verdict combined with the disk check just made.
            return output.copy(verified = output.verified && physicallyVerified, owner = executionContext)
        } finally {
            if (!accepted) artifactManager.deleteArtifact(output.artifactId)
        }
    }

    private fun mediaSource(value: String): Uri = MediaSource.uri(context, value)

    private fun secondsToMs(value: String?): Long? = value?.trim()?.takeIf { it.isNotEmpty() }?.let {
        val seconds = requireNotNull(it.toDoubleOrNull()) { "Time must be a number of seconds" }
        require(seconds >= 0.0 && seconds <= 86_400.0) { "Time is out of range" }
        (seconds * 1000).toLong()
    }
}

/** A model-supplied media address. Only attached files and granted content URIs: never a raw file path. */
internal object MediaSource {
    fun uri(context: Context, value: String): Uri {
        if (AttachmentReference.isReference(value)) {
            return Uri.fromFile(AttachmentReference.resolve(value, context.filesDir))
        }
        val uri = Uri.parse(value.trim())
        require(uri.scheme == "content") { "Use the uri from the attachment metadata" }
        return uri
    }
}
