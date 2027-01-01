package app.mnemora.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import app.mnemora.data.EncryptedImageStore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-bloat Camera2 front-camera single-shot capture for optional intruder alerts on failed
 * Mnemora unlocks (uses no extra CameraX dependency — adds 0 KB to APK size).
 * Captured bytes are encrypted immediately in memory via Android Keystore AES-256-GCM and
 * NEVER written as plaintext to internal storage, cache, or the photo gallery.
 */
object IntruderCameraCapture {
    private val inFlight = AtomicBoolean(false)

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun hasFrontCamera(context: Context): Boolean = findFrontCameraId(context) != null

    fun captureEncryptedSelfieAsync(
        context: Context,
        onComplete: (encryptedPath: String?, error: String?) -> Unit,
    ) {
        val appCtx = context.applicationContext
        if (!hasCameraPermission(appCtx)) {
            onComplete(null, "Camera permission not granted.")
            return
        }
        val cameraId = findFrontCameraId(appCtx)
        if (cameraId == null) {
            onComplete(null, "No front camera found on this device.")
            return
        }
        if (!inFlight.compareAndSet(false, true)) {
            onComplete(null, "Camera capture already in progress.")
            return
        }

        val thread = HandlerThread("mnemora-intruder-cam").apply { start() }
        val handler = Handler(thread.looper)
        val finished = AtomicBoolean(false)
        val saveFinalFrame = AtomicBoolean(false)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null

        fun finish(path: String?, error: String?) {
            if (!finished.compareAndSet(false, true)) return
            runCatching { session?.stopRepeating() }
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { reader?.close() }
            runCatching { thread.quitSafely() }
            inFlight.set(false)
            onComplete(path, error)
        }

        // Safety timeout so camera resources are never leaked.
        handler.postDelayed({ finish(null, "Camera timed out.") }, 7_000L)

        try {
            val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val chars = cm.getCameraCharacteristics(cameraId)
            val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            val streamMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val chosenSize = streamMap?.getOutputSizes(ImageFormat.JPEG)
                ?.filter { it.width in 320..1280 && it.height in 240..1280 }
                ?.minByOrNull { kotlin.math.abs(it.width - 640) }
                ?: streamMap?.getOutputSizes(ImageFormat.JPEG)?.minByOrNull { it.width * it.height }

            if (chosenSize == null) {
                finish(null, "Front camera JPEG output unavailable.")
                return
            }

            reader = ImageReader.newInstance(chosenSize.width, chosenSize.height, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ imgReader ->
                val image = runCatching { imgReader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                if (!saveFinalFrame.get()) {
                    // Discard dark AE/AF warm-up frames until exposure settles.
                    image.close()
                    return@setOnImageAvailableListener
                }
                try {
                    val buf = image.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (decoded == null) {
                        finish(null, "Could not decode front camera image.")
                        return@setOnImageAvailableListener
                    }
                    val rotated = rotateMirrorFrontBitmap(decoded, sensorOrientation)
                    val savedPath = EncryptedImageStore.encryptAndSaveStandaloneBitmap(
                        context = appCtx,
                        sourceBitmap = rotated,
                        prefix = "intruder",
                    )
                    if (rotated !== decoded && !rotated.isRecycled) rotated.recycle()
                    if (!decoded.isRecycled) decoded.recycle()
                    finish(savedPath, if (savedPath == null) "Failed to encrypt photo." else null)
                } catch (e: Throwable) {
                    finish(null, e.message ?: "Failed to save intruder photo.")
                } finally {
                    image.close()
                }
            }, handler)

            val surface = reader.surface
            @Suppress("MissingPermission")
            cm.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        device = camera
                        runCatching {
                            @Suppress("DEPRECATION")
                            camera.createCaptureSession(
                                listOf(surface),
                                object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(captureSession: CameraCaptureSession) {
                                        session = captureSession
                                        val warmupAttempts = java.util.concurrent.atomic.AtomicInteger(0)
                                        fun fireNextFrame() {
                                            if (finished.get()) return
                                            val attempt = warmupAttempts.incrementAndGet()
                                            val isFinal = attempt >= 4
                                            saveFinalFrame.set(isFinal)
                                            runCatching {
                                                val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                                    addTarget(surface)
                                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                                    set(CaptureRequest.JPEG_QUALITY, 78.toByte())
                                                    // Omit JPEG_ORIENTATION so rotateMirrorFrontBitmap applies rotation deterministically once.
                                                }.build()
                                                captureSession.capture(
                                                    req,
                                                    object : CameraCaptureSession.CaptureCallback() {
                                                        override fun onCaptureCompleted(
                                                            s: CameraCaptureSession,
                                                            r: CaptureRequest,
                                                            result: android.hardware.camera2.TotalCaptureResult,
                                                        ) {
                                                            if (!isFinal && !finished.get()) {
                                                                handler.postDelayed({ fireNextFrame() }, 160L)
                                                            }
                                                        }

                                                        override fun onCaptureFailed(
                                                            s: CameraCaptureSession,
                                                            r: CaptureRequest,
                                                            failure: android.hardware.camera2.CaptureFailure,
                                                        ) {
                                                            if (!finished.get()) {
                                                                if (!isFinal) {
                                                                    handler.postDelayed({ fireNextFrame() }, 160L)
                                                                } else {
                                                                    finish(null, "Front camera frame capture failed (reason ${failure.reason}).")
                                                                }
                                                            }
                                                        }
                                                    },
                                                    handler,
                                                )
                                            }.onFailure { err ->
                                                finish(null, err.message ?: "Capture request failed.")
                                            }
                                        }
                                        fireNextFrame()
                                    }

                                    override fun onConfigureFailed(captureSession: CameraCaptureSession) {
                                        finish(null, "Camera session configuration failed.")
                                    }
                                },
                                handler,
                            )
                        }.onFailure { err ->
                            finish(null, err.message ?: "Unable to open camera session.")
                        }
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        finish(null, "Front camera disconnected.")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        finish(null, "Front camera error ($error).")
                    }
                },
                handler,
            )
        } catch (e: Throwable) {
            finish(null, e.message ?: "Unable to start front camera.")
        }
    }

    private fun findFrontCameraId(context: Context): String? = runCatching {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        }
    }.getOrNull()

    private fun rotateMirrorFrontBitmap(bitmap: Bitmap, sensorOrientation: Int): Bitmap {
        val matrix = Matrix().apply {
            postRotate(sensorOrientation.toFloat())
            postScale(-1f, 1f)
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }
}
