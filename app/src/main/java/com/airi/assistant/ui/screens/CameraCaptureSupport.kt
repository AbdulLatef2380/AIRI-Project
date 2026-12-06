package com.airi.assistant.ui.screens

import java.io.File

/** File and result policies shared by CameraX and the external system-camera flow. */
internal object CameraCaptureSupport {
    enum class Lens { BACK, FRONT }

    /** Prevents another permission request or camera session from being opened. */
    fun canStartCapture(isBusy: Boolean, hasCameraFeature: Boolean): Boolean = !isBusy && hasCameraFeature

    fun nextLens(lens: Lens): Lens = if (lens == Lens.BACK) Lens.FRONT else Lens.BACK

    /**
     * Creates a unique, empty JPEG destination under cache/chat_attachments/, which is
     * already exposed narrowly by the app's FileProvider paths configuration.
     */
    fun createOutputFile(cacheDirectory: File): File? = runCatching {
        val attachmentDirectory = File(cacheDirectory, "chat_attachments")
        check((attachmentDirectory.exists() || attachmentDirectory.mkdirs()) && attachmentDirectory.isDirectory)
        File.createTempFile("camera_", ".jpg", attachmentDirectory)
    }.getOrNull()

    /** A successful activity result is only attachable when the output really exists and is non-empty. */
    fun isUsableResult(resultOk: Boolean, outputFile: File?): Boolean =
        resultOk && outputFile?.isFile == true && outputFile.length() > 0L
}
