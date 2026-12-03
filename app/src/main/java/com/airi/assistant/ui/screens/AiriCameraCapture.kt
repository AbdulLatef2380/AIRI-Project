package com.airi.assistant.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme

/** AIRI-owned camera surface; it never launches the device camera application. */
@Composable
internal fun AiriCameraCaptureDialog(
    onDismiss: () -> Unit,
    onCaptured: (android.graphics.Bitmap) -> Unit,
) {
    val context = LocalContext.current
    var lensFacing by remember { mutableStateOf(CameraCharacteristics.LENS_FACING_BACK) }
    var flashEnabled by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val surfaceView = remember { SurfaceView(context) }
    val controller = remember {
        AiriCameraController(
            context = context,
            onCaptured = onCaptured,
            onError = { errorMessage = it },
        )
    }

    DisposableEffect(surfaceView) {
        controller.setLensFacing(lensFacing)
        controller.setFlashEnabled(flashEnabled)
        controller.bind(surfaceView.holder)
        onDispose {
            controller.unbind()
            controller.dispose()
        }
    }
    BackHandler(onBack = onDismiss)

    Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            AndroidView(factory = { surfaceView }, modifier = Modifier.fillMaxSize())
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.airi_camera_close), tint = Color.White)
                }
                Text(stringResource(R.string.airi_camera_title), color = Color.White)
                IconButton(
                    onClick = {
                        flashEnabled = !flashEnabled
                        controller.setFlashEnabled(flashEnabled)
                    },
                ) {
                    Icon(
                        if (flashEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = stringResource(
                            if (flashEnabled) R.string.airi_camera_flash_on else R.string.airi_camera_flash_off
                        ),
                        tint = Color.White,
                    )
                }
            }
            errorMessage?.let { message ->
                Text(
                    text = message,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 36.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        lensFacing = if (lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
                            CameraCharacteristics.LENS_FACING_FRONT
                        } else CameraCharacteristics.LENS_FACING_BACK
                        controller.switchCamera(lensFacing)
                    },
                    modifier = Modifier
                        .size(52.dp)
                        .background(Color.White.copy(alpha = 0.18f), CircleShape),
                ) {
                    Icon(Icons.Default.FlipCameraAndroid, contentDescription = stringResource(R.string.airi_camera_switch), tint = Color.White)
                }
                IconButton(
                    onClick = { controller.capture() },
                    modifier = Modifier
                        .size(76.dp)
                        .background(Color.White, CircleShape),
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = stringResource(R.string.airi_camera_capture), tint = AiriTheme.background)
                }
                Spacer(Modifier.size(52.dp))
            }
        }
    }
}

private class AiriCameraController(
    private val context: Context,
    private val onCaptured: (android.graphics.Bitmap) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("airi-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var holder: SurfaceHolder? = null
    private var surfaceCallback: SurfaceHolder.Callback? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var lensFacing = CameraCharacteristics.LENS_FACING_BACK
    private var flashEnabled = false

    fun setLensFacing(value: Int) { lensFacing = value }
    fun setFlashEnabled(value: Boolean) {
        flashEnabled = value
        handler.post { restartPreview() }
    }

    fun bind(newHolder: SurfaceHolder) {
        holder = newHolder
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { openCamera() }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) { closeCamera() }
        }
        surfaceCallback = callback
        newHolder.addCallback(callback)
        if (newHolder.surface.isValid) openCamera()
    }

    fun unbind() {
        surfaceCallback?.let { callback -> holder?.removeCallback(callback) }
        surfaceCallback = null
        closeCamera()
        // Do not stop the HandlerThread here. A surface can be destroyed and
        // recreated while the dialog/controller remains composed; stopping it
        // made the next bind post work to a dead looper. Final thread shutdown
        // belongs to dispose(), which is tied to the controller lifetime.
    }

    fun dispose() {
        unbind()
        thread.quitSafely()
    }

    fun switchCamera(value: Int) {
        lensFacing = value
        handler.post {
            closeCamera()
            if (holder?.surface?.isValid == true) openCamera()
        }
    }

    fun capture() {
        handler.post {
            val activeSession = session ?: return@post
            val activeCamera = camera ?: return@post
            val request = activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(requireNotNull(reader).surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                if (flashEnabled) set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
            }.build()
            runCatching { activeSession.capture(request, null, handler) }
                .onFailure { onError(context.getString(R.string.airi_camera_capture_failed)) }
        }
    }

    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onError(context.getString(R.string.airi_camera_permission_required))
            return
        }
        val id = cameraManager.cameraIdList.firstOrNull { cameraId ->
            cameraManager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.LENS_FACING) == lensFacing
        } ?: cameraManager.cameraIdList.firstOrNull() ?: run {
            onError(context.getString(R.string.airi_camera_unavailable))
            return
        }
        runCatching {
            reader?.close()
            reader = ImageReader.newInstance(1280, 720, android.graphics.ImageFormat.JPEG, 2).also { imageReader ->
                imageReader.setOnImageAvailableListener({ source ->
                    source.acquireLatestImage()?.use { image ->
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let(onCaptured)
                    }
                }, handler)
            }
            cameraManager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    createSession()
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close(); camera = null; onError(context.getString(R.string.airi_camera_error))
                }
            }, handler)
        }.onFailure { onError(context.getString(R.string.airi_camera_open_failed)) }
    }

    private fun createSession() {
        val activeCamera = camera ?: return
        val previewSurface = holder?.surface ?: return
        val imageSurface = reader?.surface ?: return
        activeCamera.createCaptureSession(
            listOf(previewSurface, imageSurface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(newSession: CameraCaptureSession) {
                    session = newSession
                    runCatching {
                        val request = activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(previewSurface)
                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                            if (flashEnabled) set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        }.build()
                        newSession.setRepeatingRequest(request, null, handler)
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) { onError(context.getString(R.string.airi_camera_preview_failed)) }
            },
            handler,
        )
    }

    private fun restartPreview() {
        val current = session ?: return
        val activeCamera = camera ?: return
        val previewSurface = holder?.surface ?: return
        runCatching {
            val request = activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                if (flashEnabled) set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
            current.setRepeatingRequest(request, null, handler)
        }
    }

    private fun closeCamera() {
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { reader?.close() }
        session = null
        camera = null
        reader = null
    }
}
