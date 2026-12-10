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
        put("traceId", traceId ?: JSONObject.NULL)
        put("verified", verified)
        put("deliveryState", deliveryState.name.lowercase())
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
            val runId = request.runId
            val stepId = request.stepId
            if (!runId.isNullOrBlank() && !stepId.isNullOrBlank()) ArtifactExecutionContext(task, runId, stepId) else null
        }
        val result: Any = when (request.toolName) {
            "generate_presentation" -> GeneratedArtifactService(artifactManager, executionContext).generatePresentation(
                request.sessionId, filename ?: "airi-presentation.odp", args.getValue("content"), run, trace,
            )
            "generate_document" -> GeneratedArtifactService(artifactManager, executionContext).generateDocument(
                request.sessionId, filename ?: "airi-document.md", args.getValue("content"), runId = run, traceId = trace,
            )
            "generate_text_artifact" -> GeneratedArtifactService(artifactManager, executionContext).generateTextArtifact(
                request.sessionId, filename ?: "airi-artifact.txt", args.getValue("content"), run, trace,
            )
            "generate_spreadsheet" -> GeneratedArtifactService(artifactManager, executionContext).generateSpreadsheet(
                request.sessionId, filename ?: "airi-spreadsheet.xlsx", args.getValue("content"), run, trace,
            )
            "generate_pdf" -> GeneratedArtifactService(artifactManager, executionContext).generatePdf(
                request.sessionId, filename ?: "airi-report.pdf", args.getValue("content"), run, trace,
            )
            "generate_website" -> GeneratedArtifactService(artifactManager, executionContext).generateWebsite(
                request.sessionId, filename ?: "airi-website.html", args.getValue("content"), run, trace,
            )
            "generate_app" -> GeneratedArtifactService(artifactManager, executionContext).generateApp(
                request.sessionId, filename ?: "airi-app-source.zip", args.getValue("content"), run, trace,
            )
            "compress_files" -> GeneratedArtifactService(artifactManager, executionContext).compressFiles(
                request.sessionId,
                args.getValue("artifact_ids").split(',').map(String::trim).filter(String::isNotBlank),
                filename ?: "airi-artifacts.zip",
                run,
                trace,
            )
            "process_image", "generate_image" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).processImage(
                request.sessionId,
                Uri.parse(args.getValue("uri")),
                filename ?: "airi-image.jpg",
                runId = run,
                traceId = trace,
            )
            "generate_image_from_prompt" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).generateImageFromPrompt(
                request.sessionId, args.getValue("prompt"), outputName = filename ?: "airi-generated-image.jpg", runId = run, traceId = trace,
            )
            "generate_music_from_prompt" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).generateMusicFromPrompt(
                request.sessionId, args.getValue("prompt"), filename ?: "airi-generated-music.mp3", run, trace,
            )
            "generate_video_from_prompt" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).generateVideoFromPrompt(
                request.sessionId,
                args.getValue("prompt"),
                filename ?: "airi-generated-video.mp4",
                args["duration_seconds"]?.toIntOrNull() ?: 5,
                args["aspect_ratio"] ?: "16:9",
                run,
                trace,
            )
            "process_audio", "generate_audio" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).processAudio(
                request.sessionId, Uri.parse(args.getValue("uri")), filename ?: "airi-audio.m4a", runId = run, traceId = trace,
            )
            "process_video", "generate_video" -> MediaArtifactService(context, artifactManager, executionContext = executionContext).processVideo(
                request.sessionId, Uri.parse(args.getValue("uri")), filename ?: "airi-video.mp4", run, trace,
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
                verified = true,
                deliveryState = if (result.downloadUri == null) ArtifactGenerationOutput.DeliveryState.OPENABLE_ONLY else ArtifactGenerationOutput.DeliveryState.OPEN_AND_SHAREABLE,
            )
            is MediaArtifactService.MediaArtifactLink -> ArtifactGenerationOutput(
                artifactId = result.artifactId,
                fileName = result.fileName,
                mimeType = result.mimeType,
                size = result.size,
                sha256 = result.sha256,
                previewUri = result.link,
                downloadUri = result.downloadUri,
                provenance = "${result.operation}; ${result.notice.orEmpty()}".trim(';', ' '),
                runId = result.runId,
                traceId = result.traceId,
                verified = true,
                deliveryState = if (result.downloadUri == null) ArtifactGenerationOutput.DeliveryState.OPENABLE_ONLY else ArtifactGenerationOutput.DeliveryState.OPEN_AND_SHAREABLE,
            )
            else -> error("Unsupported artifact result")
        }
        check(output.artifactId.isNotBlank() && output.previewUri.isNotBlank()) { "Artifact result is missing its canonical identity" }
        check(artifactManager.verifyArtifact(output.artifactId)) { "Artifact was not verified on disk" }
        return output
    }
}
