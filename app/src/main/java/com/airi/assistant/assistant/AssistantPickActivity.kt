package com.airi.assistant.assistant

import android.Manifest
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import kotlin.concurrent.thread

/** An assistant session cannot receive activity results, so this invisible screen does it for the bar. */
class AssistantPickActivity : ComponentActivity() {
    private var shot: File? = null
    private var delivered = false

    private val photo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { deliver(it) }
    private val document = registerForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(it) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        deliver(if (taken) shot?.let(::uriFor) else null)
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) shoot() else deliver(null, failed = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shot = savedInstanceState?.getString(SHOT)?.let(::File)
        if (savedInstanceState != null) return
        runCatching {
            when (intent.getStringExtra(KIND)) {
                CAMERA -> permission.launch(Manifest.permission.CAMERA)
                PHOTO -> photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                else -> document.launch(arrayOf("*/*"))
            }
        }.onFailure { deliver(null, failed = true) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SHOT, shot?.path)
    }

    private fun uriFor(file: File) = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)

    private fun shoot() {
        runCatching {
            val folder = File(cacheDir, "chat_attachments").apply { mkdirs() }
            val file = File.createTempFile("camera", ".jpg", folder)
            shot = file
            camera.launch(uriFor(file))
        }.onFailure { deliver(null, failed = true) }
    }

    private fun deliver(uri: Uri?, failed: Boolean = false) {
        delivered = true
        if (uri == null) {
            shot?.delete()
            AssistantAttachments.deliver(null, failed)
            finish()
            return
        }
        val app = applicationContext
        thread {
            val item = runCatching { AssistantAttachments.load(app, uri) }.getOrNull()
            shot?.delete()
            runOnUiThread {
                AssistantAttachments.deliver(item, item == null)
                finish()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && !delivered) AssistantAttachments.deliver(null, false)
        super.onDestroy()
    }

    companion object {
        const val KIND = "kind"
        const val CAMERA = "camera"
        const val PHOTO = "photo"
        const val FILE = "file"
        private const val SHOT = "shot"
    }
}
