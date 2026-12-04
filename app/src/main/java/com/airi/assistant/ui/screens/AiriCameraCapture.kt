package com.airi.assistant.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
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
    onCaptured: (Bitmap) -> Unit,
) {
    val context = LocalContext.current
    var lensFacing by remember { mutableStateOf(CameraCharacteristics.LENS_FACING_BACK) }
    var flashEnabled by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val surfaceView = remember { SurfaceView(context) }
    val controller = remember {
        AiriCameraController(
            context = context,
            onCaptured = onCaptured,
            onError = { errorMessage = it },
            onCaptureStateChanged = { isCapturing = it },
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
                IconButton(onClick = onDismiss, enabled = !isCapturing) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.airi_camera_close), tint = Color.White)
                }
                Text(stringResource(R.string.airi_camera_title), color = Color.White)
                IconButton(
                    onClick = {
                        flashEnabled = !flashEnabled
                        controller.setFlashEnabled(flashEnabled)
                    },
                    enabled = !isCapturing,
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
                    enabled = !isCapturing,
                    modifier = Modifier
                        .size(52.dp)
                        .background(Color.White.copy(alpha = 0.18f), CircleShape),
                ) {
                    Icon(Icons.Default.FlipCameraAndroid, contentDescription = stringResource(R.string.airi_camera_switch), tint = Color.White)
                }
                IconButton(
                    onClick = { controller.capture() },
                    enabled = !isCapturing,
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
    private val onCaptured: (Bitmap) -> Unit,
    private val onError: (String) -> Unit,
    private val onCaptureStateChanged: (Boolean) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("airi-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var holder: SurfaceHolder? = null
    private var surfaceCallback: SurfaceHolder.Callback? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var cameraCharacteristics: CameraCharacteristics? = null
    private var lensFacing = CameraCharacteristics.LENS_FACING_BACK
    private var flashEnabled = false
    private var disposed = false
    private var cameraGeneration = 0L
    private var captureGeneration = 0L
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var captureTimeoutRunnable: Runnable? = null

    fun setLensFacing(value: Int) { lensFacing = value }

    fun setFlashEnabled(value: Boolean) {
        flashEnabled = value
        if (!disposed) handler.post { restartPreview() }
    }

    fun bind(newHolder: SurfaceHolder) {
        holder = newHolder
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (!disposed) handler.post { openCamera() }
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (width > 0 && height > 0 && (width != surfaceWidth || height != surfaceHeight)) {
                    surfaceWidth = width
                    surfaceHeight = height
                    handler.post { restartCameraIfNeeded(force = true) }
                }
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceWidth = 0
                surfaceHeight = 0
                closeCamera()
            }
        }
        surfaceCallback = callback
        newHolder.addCallback(callback)
        if (newHolder.surface.isValid && !disposed) handler.post { openCamera() }
    }

    fun unbind() {
        surfaceCallback?.let { callback -> holder?.removeCallback(callback) }
        surfaceCallback = null
        closeCamera()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        surfaceCallback?.let { callback -> holder?.removeCallback(callback) }
        surfaceCallback = null
        // Close Camera2 objects on their owner looper before stopping it. This
        // serializes close against pending open/configure/image callbacks.
        if (!handler.post {
                closeCameraOnHandler()
                thread.quitSafely()
            }
        ) {
            thread.quitSafely()
        }
    }

    fun switchCamera(value: Int) {
        lensFacing = value
        handler.post { restartCameraIfNeeded(force = true) }
    }

    fun capture() {
        handler.post {
            if (disposed || captureGeneration != 0L) return@post
            val activeSession = session ?: run {
                reportError(context.getString(R.string.airi_camera_capture_failed))
                return@post
            }
            val activeCamera = camera ?: run {
                reportError(context.getString(R.string.airi_camera_capture_failed))
                return@post
            }
            val activeReader = reader ?: run {
                reportError(context.getString(R.string.airi_camera_capture_failed))
                return@post
            }
            val generation = ++captureGeneration
            postCaptureState(true)
            val request = runCatching {
                activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(activeReader.surface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
                    if (flashEnabled && hasFlash()) {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                    }
                }.build()
            }.getOrElse {
                finishCapture(generation)
                reportError(context.getString(R.string.airi_camera_capture_failed))
                return@post
            }
            val captureAccepted = runCatching {
                activeSession.capture(request, null, handler)
            }.isSuccess
            if (!captureAccepted) {
                finishCapture(generation)
                reportError(context.getString(R.string.airi_camera_capture_failed))
                return@post
            }
            captureTimeoutRunnable = Runnable {
                if (captureGeneration == generation) {
                    finishCapture(generation)
                    reportError(context.getString(R.string.airi_camera_capture_failed))
                }
            }
            handler.postDelayed(requireNotNull(captureTimeoutRunnable), CAPTURE_TIMEOUT_MS)
        }
    }

    private fun openCamera() {
        if (disposed || holder?.surface?.isValid != true) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            reportError(context.getString(R.string.airi_camera_permission_required))
            return
        }
        val selected = runCatching {
            cameraManager.cameraIdList.firstOrNull { cameraId ->
                cameraManager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.LENS_FACING) == lensFacing
            } ?: cameraManager.cameraIdList.firstOrNull()
        }.getOrNull() ?: run {
            reportError(context.getString(R.string.airi_camera_unavailable))
            return
        }
        val characteristics = runCatching { cameraManager.getCameraCharacteristics(selected) }.getOrNull() ?: run {
            reportError(context.getString(R.string.airi_camera_open_failed))
            return
        }
        val generation = ++cameraGeneration
        cameraCharacteristics = characteristics
        runCatching {
            reader?.close()
            val size = chooseJpegSize(characteristics)
            reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2).also { imageReader ->
                imageReader.setOnImageAvailableListener({ source ->
                    source.acquireLatestImage()?.use { image ->
                        val buffer = image.planes.firstOrNull()?.buffer ?: return@use
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bitmap == null) {
                            if (captureGeneration != 0L) finishCapture(captureGeneration)
                            reportError(context.getString(R.string.airi_camera_capture_failed))
                        } else if (captureGeneration != 0L && generation == cameraGeneration) {
                            finishCapture(captureGeneration)
                            postMain {
                                if (generation == cameraGeneration) onCaptured(bitmap)
                                else if (!bitmap.isRecycled) bitmap.recycle()
                            }
                        } else {
                            bitmap.recycle()
                        }
                    }
                }, handler)
            }
            cameraManager.openCamera(selected, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (disposed || generation != cameraGeneration) {
                        device.close()
                        return
                    }
                    camera = device
                    createSession(generation)
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (generation == cameraGeneration) {
                        camera = null
                        session = null
                        reportError(context.getString(R.string.airi_camera_error))
                    }
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (generation == cameraGeneration) {
                        camera = null
                        session = null
                        reportError(context.getString(R.string.airi_camera_error))
                    }
                }
            }, handler)
        }.onFailure { reportError(context.getString(R.string.airi_camera_open_failed)) }
    }

    private fun createSession(generation: Long) {
        val activeCamera = camera ?: return
        val previewSurface = holder?.surface ?: return
        val imageSurface = reader?.surface ?: return
        runCatching {
            activeCamera.createCaptureSession(
                listOf(previewSurface, imageSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(newSession: CameraCaptureSession) {
                        if (disposed || generation != cameraGeneration) {
                            newSession.close()
                            return
                        }
                        session = newSession
                        runCatching {
                            val request = activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(previewSurface)
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                if (flashEnabled && hasFlash()) set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                            }.build()
                            newSession.setRepeatingRequest(request, null, handler)
                        }.onFailure { reportError(context.getString(R.string.airi_camera_preview_failed)) }
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        session.close()
                        reportError(context.getString(R.string.airi_camera_preview_failed))
                    }
                },
                handler,
            )
        }.onFailure { reportError(context.getString(R.string.airi_camera_preview_failed)) }
    }

    private fun restartCameraIfNeeded(force: Boolean = false) {
        if (!force && session != null && camera != null) return
        closeCamera()
        if (holder?.surface?.isValid == true) openCamera()
    }

    private fun restartPreview() {
        val current = session ?: return
        val activeCamera = camera ?: return
        val previewSurface = holder?.surface ?: return
        runCatching {
            val request = activeCamera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                if (flashEnabled && hasFlash()) set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
            current.setRepeatingRequest(request, null, handler)
        }.onFailure { reportError(context.getString(R.string.airi_camera_preview_failed)) }
    }

    private fun finishCapture(generation: Long) {
        if (captureGeneration != generation) return
        captureGeneration = 0L
        captureTimeoutRunnable?.let(handler::removeCallbacks)
        captureTimeoutRunnable = null
        postCaptureState(false)
    }

    private fun postCaptureState(capturing: Boolean) = postMain { onCaptureStateChanged(capturing) }

    private fun reportError(message: String) {
        if (!disposed) postMain {
            onCaptureStateChanged(false)
            onError(message)
        }
    }

    private fun postMain(block: () -> Unit) {
        if (!disposed) mainHandler.post { if (!disposed) block() }
    }

    private fun hasFlash(): Boolean = cameraCharacteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

    private fun jpegOrientation(): Int {
        val rotation = runCatching {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation
        }.getOrDefault(Surface.ROTATION_0)
        val deviceDegrees = rotation * 90
        val sensor = cameraCharacteristics?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        return if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensor - deviceDegrees + 360) % 360
        } else {
            (sensor + deviceDegrees) % 360
        }
    }

    private fun chooseJpegSize(characteristics: CameraCharacteristics): Size {
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG)
            .orEmpty()
        if (sizes.isEmpty()) return Size(1280, 720)
        val bounded = sizes.filter { maxOf(it.width, it.height) <= MAX_CAPTURE_EDGE }
        return (bounded.ifEmpty { sizes.toList() }).minByOrNull { size ->
            kotlin.math.abs(size.width.toLong() * size.height - TARGET_PIXELS)
        } ?: sizes.first()
    }

    private fun closeCamera() {
        if (Looper.myLooper() != thread.looper) {
            if (!disposed) handler.post { closeCameraOnHandler() }
            return
        }
        closeCameraOnHandler()
    }

    private fun closeCameraOnHandler() {
        cameraGeneration++
        captureGeneration = 0L
        captureTimeoutRunnable?.let(handler::removeCallbacks)
        captureTimeoutRunnable = null
        postCaptureState(false)
        runCatching { session?.close() }
        runCatching { camera?.close() }
        runCatching { reader?.close() }
        session = null
        camera = null
        reader = null
        cameraCharacteristics = null
    }

    private companion object {
        const val CAPTURE_TIMEOUT_MS = 8_000L
        const val MAX_CAPTURE_EDGE = 1920
        const val TARGET_PIXELS = 1920L * 1080L
    }
}
