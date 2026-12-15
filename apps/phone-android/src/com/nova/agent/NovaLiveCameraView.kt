package com.nova.agent

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.view.View

/** Foreground-only, owner-started camera preview. Frames leave this view only on an explicit tap. */
class NovaLiveCameraView(
    private val activity: NovaMainActivity,
    private val report: (String) -> Unit
) : TextureView(activity), TextureView.SurfaceTextureListener {
    private val handler = Handler(Looper.getMainLooper())
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var surface: Surface? = null
    private var generation = 0
    private var active = false
    private var requested = false

    init { surfaceTextureListener = this }
    fun isActive() = active
    fun start() {
        if (active) return
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            report("Allow camera access, then tap Start camera preview again.")
            activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), 9124)
            return
        }
        if (!isAttachedToWindow || windowVisibility != View.VISIBLE) {
            report("Camera preview is not visible.")
            return
        }
        if (!isAvailable) {
            requested = true
            report("Preparing camera preview…")
            return
        }
        requested = false
        val texture = surfaceTexture ?: return
        val g = ++generation
        active = true
        try {
            val manager = activity.getSystemService(android.content.Context.CAMERA_SERVICE) as CameraManager
            val ids = manager.cameraIdList
            val id = ids.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull() ?: throw IllegalStateException("No camera available")
            val sizes = manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)
            val size = sizes?.minByOrNull { kotlin.math.abs(it.width - 640) + kotlin.math.abs(it.height - 480) }
            texture.setDefaultBufferSize(size?.width ?: 640, size?.height ?: 480)
            val target = Surface(texture)
            surface = target
            report("Opening camera preview…")
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!active || g != generation) { camera.close(); return }
                    device = camera
                    try {
                        camera.createCaptureSession(listOf(target), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                if (!active || g != generation) { s.close(); return }
                                session = s
                                try {
                                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    request.addTarget(target)
                                    s.setRepeatingRequest(request.build(), null, handler)
                                    report("Camera preview live. Use frame attaches a single image.")
                                } catch (_: Exception) { fail(g) }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) { s.close(); fail(g) }
                        }, handler)
                    } catch (_: Exception) { fail(g) }
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); fail(g) }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); fail(g) }
            }, handler)
        } catch (_: Exception) { fail(g) }
    }
    private fun fail(g: Int) {
        if (g == generation) { stop(); report("Camera preview unavailable. Check camera permission or whether another app is using it.") }
    }
    fun frame(): Bitmap? = if (active && isAvailable) try { getBitmap(640, 480) } catch (_: Exception) { null } else null
    fun stop() {
        generation++
        requested = false
        active = false
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { surface?.release() } catch (_: Exception) {}
        session = null; device = null; surface = null
    }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != View.VISIBLE && active) { stop(); report("Camera preview stopped while the app is hidden.") }
    }
    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (requested) start()
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { stop(); return true }
}
