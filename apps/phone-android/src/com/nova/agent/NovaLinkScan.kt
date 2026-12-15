package com.nova.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/**
 * NovaLinkScan — vc102 / v15.5.15: the QR pairing scanner.
 *
 * She scans the pairing code the computer shows (owner order
 * 2026-11-19 16:00 EST: pairing is by QR code, from the scan
 * alone — no typing, no approval link). The code carries the
 * record's NOVA1- payload; a successful decode goes straight
 * to NovaLink.pairFromCode, exactly as a pasted code does.
 *
 * The stack is the one the platform inspection settled:
 * vendored ZXing core (pure Java, no Play services, no
 * CameraX / ML Kit) over the framework Camera2 API — back
 * camera, YUV_420_888 frames, the Y plane into a
 * PlanarYUVLuminanceSource, HybridBinarizer, MultiFormatReader
 * with a QR_CODE hint, attempts throttled to about five a
 * second. Scanning is foreground-only: the overlay lives on
 * the activity's root frame (NovaMainActivity.faceRoot, the
 * host the tree's other full-screen overlays use) and every
 * camera resource is released on every exit path — decode,
 * Cancel, error, or the preview surface going away.
 *
 * CAMERA is a runtime permission, asked for at scan time
 * (request code 9023; NovaMainActivity's permission-result
 * branch calls [onPermissionResult]). Denial is not a dead
 * end: she says so in chat and names the rescues on the
 * Connection page (paste the code, or read it from a photo).
 *
 * The photo rescue ([startPhotoPick] / [handlePhotoResult],
 * request code 9024) decodes a still picture of the code with
 * the same ZXing core — RGBLuminanceSource, HybridBinarizer
 * first, then GlobalHistogramBinarizer and the inverted
 * source — and pairs through the same door.
 */
object NovaLinkScan {

    /** Permission request code of record for the scan's
     *  CAMERA ask (NovaMainActivity routes its result here). */
    const val CAMERA_REQUEST = 9023

    /** Activity-result request code of record for the photo
     *  rescue's image pick (NovaMainActivity routes its
     *  result to [handlePhotoResult]). */
    const val PHOTO_REQUEST = 9024

    // ---------- live-scan state (one scan at a time) ----------

    private var overlay: FrameLayout? = null
    private var textureView: TextureView? = null
    private var imageReader: ImageReader? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    @Volatile private var scanning = false
    @Volatile private var lastAttemptMs = 0L

    // ---------- entry: permission first ----------

    /**
     * The scan door. Without the CAMERA permission she asks
     * for it and returns — the answer comes back through
     * [onPermissionResult]. With it, the scan overlay opens.
     */
    fun start(act: android.app.Activity) {
        val granted = try {
            act.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        } catch (e: Exception) {
            false
        }
        if (!granted) {
            try {
                act.requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
            } catch (e: Exception) {
                NovaChat.surfaceNote("I could not ask Android for the camera — the pairing code can be pasted, or read from a photo, on the Connection page in Settings instead.")
            }
            return
        }
        openOverlay(act)
    }

    /** NovaMainActivity's permission-result branch lands
     *  here: granted opens the scan; refused names the
     *  rescues in her voice, in chat. */
    fun onPermissionResult(act: android.app.Activity, granted: Boolean) {
        if (granted) {
            openOverlay(act)
        } else {
            NovaChat.surfaceNote("The camera was refused, so I cannot scan the pairing code. No harm done — the code can be pasted, or read from a photo, on the Connection page in Settings.")
        }
    }

    // ---------- the overlay ----------

    private fun openOverlay(act: android.app.Activity) {
        if (overlay != null) return
        val root = try {
            (act as? NovaMainActivity)?.faceRoot()
                ?: (act.window.decorView as android.widget.FrameLayout)
        } catch (e: Exception) {
            NovaChat.surfaceNote("I could not open the scanner just now — the pairing code can be pasted, or read from a photo, on the Connection page in Settings instead.")
            return
        }
        val frame = FrameLayout(act)
        // vc102 (theme census): the overlay ground is a theme
        // token, never a colour literal — the preview fills the
        // frame above it in any case.
        frame.setBackgroundColor(NovaTheme.bg())

        val preview = TextureView(act)
        frame.addView(
            preview,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val column = LinearLayout(act)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(
            NovaUi.dp(act, 20), NovaUi.dp(act, 24),
            NovaUi.dp(act, 20), NovaUi.dp(act, 24)
        )
        // vc102 (theme census): the hint rides a themed surface
        // band so its text token stays readable over the preview
        // in both themes — no colour literals.
        column.setBackgroundColor(NovaTheme.surface())
        val hint = NovaUi.text(
            act,
            "Point the camera at the pairing code on your computer. Pairing finishes on its own the moment the code is read.",
            15f, NovaTheme.text()
        )
        column.addView(hint)
        val cancel = Button(act)
        cancel.text = "Cancel"
        cancel.isAllCaps = false
        cancel.setOnClickListener { closeOverlay() }
        val cancelLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        cancelLp.topMargin = NovaUi.dp(act, 16)
        cancelLp.gravity = Gravity.CENTER_HORIZONTAL
        column.addView(cancel, cancelLp)
        val columnLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        columnLp.gravity = Gravity.BOTTOM
        frame.addView(column, columnLp)

        root.addView(
            frame,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        overlay = frame
        textureView = preview
        scanning = true
        lastAttemptMs = 0L

        preview.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                startCamera(act)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                closeCamera()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
            }
        }
        if (preview.isAvailable) {
            startCamera(act)
        }
    }

    /** Close everything, cleanly, from any exit path: the
     *  camera, the session, the reader, the camera thread,
     *  and the overlay itself. Safe to call twice. */
    private fun closeOverlay() {
        scanning = false
        closeCamera()
        val frame = overlay
        overlay = null
        textureView = null
        if (frame != null) {
            (frame.parent as? ViewGroup)?.removeView(frame)
        }
    }

    private fun closeCamera() {
        try {
            captureSession?.close()
        } catch (e: Exception) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (e: Exception) {
        }
        cameraDevice = null
        try {
            imageReader?.close()
        } catch (e: Exception) {
        }
        imageReader = null
        try {
            cameraThread?.quitSafely()
        } catch (e: Exception) {
        }
        cameraThread = null
        cameraHandler = null
    }

    // ---------- Camera2 ----------

    @Suppress("DEPRECATION")
    private fun startCamera(act: android.app.Activity) {
        if (!scanning || cameraDevice != null) return
        val thread = HandlerThread("nova-link-scan")
        thread.start()
        cameraThread = thread
        val handler = Handler(thread.looper)
        cameraHandler = handler
        try {
            val manager = act.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var backId: String? = null
            var anyId: String? = null
            for (id in manager.cameraIdList) {
                if (anyId == null) anyId = id
                val facing = manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    backId = id
                    break
                }
            }
            val cameraId = backId ?: anyId ?: throw IllegalStateException("no camera on this phone")
            val size = pickFrameSize(manager, cameraId)

            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                onFrame(act, r)
            }, handler)

            val previewTexture = textureView?.surfaceTexture
            if (previewTexture == null) {
                closeOverlay()
                return
            }
            previewTexture.setDefaultBufferSize(size.width, size.height)
            val previewSurface = Surface(previewTexture)

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (!scanning) {
                        try {
                            device.close()
                        } catch (e: Exception) {
                        }
                        return
                    }
                    cameraDevice = device
                    try {
                        device.createCaptureSession(
                            listOf(previewSurface, reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (!scanning) {
                                        try {
                                            session.close()
                                        } catch (e: Exception) {
                                        }
                                        return
                                    }
                                    captureSession = session
                                    try {
                                        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                        builder.addTarget(previewSurface)
                                        builder.addTarget(reader.surface)
                                        builder.set(
                                            CaptureRequest.CONTROL_AF_MODE,
                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                        )
                                        session.setRepeatingRequest(builder.build(), null, handler)
                                    } catch (e: Exception) {
                                        failScan(act, "The camera opened but the preview would not start.")
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    failScan(act, "The camera opened but the preview would not start.")
                                }
                            },
                            handler
                        )
                    } catch (e: Exception) {
                        failScan(act, "The camera opened but the preview would not start.")
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    try {
                        device.close()
                    } catch (e: Exception) {
                    }
                    if (cameraDevice === device) cameraDevice = null
                }

                override fun onError(device: CameraDevice, error: Int) {
                    try {
                        device.close()
                    } catch (e: Exception) {
                    }
                    if (cameraDevice === device) cameraDevice = null
                    failScan(act, "The camera hit a problem and closed.")
                }
            }, handler)
        } catch (e: SecurityException) {
            closeOverlay()
            NovaChat.surfaceNote("Android would not let me use the camera — the pairing code can be pasted, or read from a photo, on the Connection page in Settings instead.")
        } catch (e: Exception) {
            failScan(act, "The camera would not open on this phone.")
        }
    }

    /** A scan failure that is not the owner's Cancel: close
     *  everything and say what happened, with the rescues. */
    private fun failScan(act: android.app.Activity, what: String) {
        val wasScanning = scanning
        act.runOnUiThread { closeOverlay() }
        if (wasScanning) {
            NovaChat.surfaceNote("$what The pairing code can be pasted, or read from a photo, on the Connection page in Settings instead.")
        }
    }

    /** The frame size for the reader: the largest YUV size
     *  at or under 1920×1080 the back camera offers, falling
     *  back to 1280×720 when the list cannot be read. */
    private fun pickFrameSize(manager: CameraManager, cameraId: String): Size {
        try {
            val map = manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)
            if (sizes != null && sizes.isNotEmpty()) {
                val under = sizes.filter { it.width <= 1920 && it.height <= 1080 }
                val pool = if (under.isNotEmpty()) under else sizes.toList()
                return pool.maxByOrNull { it.width.toLong() * it.height.toLong() } ?: Size(1280, 720)
            }
        } catch (e: Exception) {
            // The fallback below is the honest default.
        }
        return Size(1280, 720)
    }

    // ---------- frame decode (camera thread) ----------

    private fun onFrame(act: android.app.Activity, reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            if (!scanning) return
            val now = System.currentTimeMillis()
            if (now - lastAttemptMs < 200L) return
            lastAttemptMs = now
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val buffer = plane.buffer.duplicate()
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            // Repack the Y plane tight (row/pixel stride
            // handled), the shape PlanarYUVLuminanceSource
            // reads.
            val data = ByteArray(width * height)
            for (row in 0 until height) {
                val srcBase = row * rowStride
                val dstBase = row * width
                for (col in 0 until width) {
                    data[dstBase + col] = buffer.get(srcBase + col * pixelStride)
                }
            }
            val source = PlanarYUVLuminanceSource(
                data, width, height, 0, 0, width, height, false
            )
            val text = decode(source, tryHarder = false, extraBinarizers = false)
            if (text != null && scanning) {
                scanning = false
                act.runOnUiThread {
                    closeOverlay()
                    finishPair(act, text)
                }
            }
        } catch (e: Exception) {
            // A bad frame is skipped, never fatal — the next
            // frame gets its own attempt.
        } finally {
            try {
                image.close()
            } catch (e: Exception) {
            }
        }
    }

    // ---------- the photo rescue ----------

    /** Pick a photo of the pairing code from the phone's
     *  pictures; the result returns through
     *  [handlePhotoResult] (request code 9024). */
    fun startPhotoPick(act: android.app.Activity) {
        try {
            val intent = Intent(Intent.ACTION_PICK)
            intent.type = "image/*"
            intent.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
            act.startActivityForResult(intent, PHOTO_REQUEST)
        } catch (e: Exception) {
            NovaChat.surfaceNote("I could not open your photos just now — the pairing code can also be pasted on the Connection page in Settings.")
        }
    }

    /** Decode the picked photo off the UI thread, then pair
     *  through the same door a live scan uses. A photo with
     *  no readable code is named as such, with the paste
     *  rescue standing. */
    fun handlePhotoResult(act: android.app.Activity, data: Intent?) {
        val uri: Uri = data?.data ?: return
        Thread {
            val text = try {
                decodePhoto(act, uri)
            } catch (e: Exception) {
                null
            }
            act.runOnUiThread {
                if (text != null) {
                    finishPair(act, text)
                } else {
                    NovaChat.surfaceNote("I could not read a pairing code from that photo — a clearer, closer photo may work, and the code can always be pasted on the Connection page in Settings.")
                }
            }
        }.start()
    }

    /** Load the photo downsampled to at most 2048px on a
     *  side and try to read a code from it. Null when the
     *  photo cannot be loaded or holds no readable code. */
    private fun decodePhoto(act: android.app.Activity, uri: Uri): String? {
        val resolver = act.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
            sample *= 2
        }
        val bitmap: Bitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(
                stream, null,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } ?: return null
        try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) return null
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            return decode(source, tryHarder = true, extraBinarizers = true)
        } finally {
            try {
                bitmap.recycle()
            } catch (e: Exception) {
            }
        }
    }

    // ---------- shared decode + pair ----------

    /**
     * One decode pass over a luminance source: HybridBinarizer
     * always; for a still photo ([extraBinarizers]) also
     * GlobalHistogramBinarizer and the inverted source — a
     * photographed screen defeats the first binarizer often
     * enough that the rescue earns the extra attempts. Null
     * when no code reads.
     */
    private fun decode(
        source: com.google.zxing.LuminanceSource,
        tryHarder: Boolean,
        extraBinarizers: Boolean
    ): String? {
        val hints = HashMap<DecodeHintType, Any>()
        hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
        if (tryHarder) {
            hints[DecodeHintType.TRY_HARDER] = true
        }
        val binarizers = ArrayList<com.google.zxing.Binarizer>()
        binarizers.add(HybridBinarizer(source))
        if (extraBinarizers) {
            binarizers.add(GlobalHistogramBinarizer(source))
            binarizers.add(HybridBinarizer(source.invert()))
            binarizers.add(GlobalHistogramBinarizer(source.invert()))
        }
        for (binarizer in binarizers) {
            try {
                val reader = MultiFormatReader()
                reader.setHints(hints)
                val result = reader.decode(BinaryBitmap(binarizer))
                val text = result.text
                if (!text.isNullOrEmpty()) return text
            } catch (e: Exception) {
                // Not found in this pass — the next binarizer
                // (or the next frame) gets its turn.
            }
        }
        return null
    }

    /** The one sink for a decoded code, from a live scan or
     *  a photo alike: pair from the code, say the outcome in
     *  her voice, and on success check the new connection. */
    private fun finishPair(act: android.app.Activity, decoded: String) {
        val result = NovaLink.pairFromCode(act, decoded)
        if (result.ok) {
            NovaChat.surfaceNote("Paired with your computer — the code scanned clean. I am checking the connection now.")
            NovaLink.checkNow(act, null)
        } else {
            NovaChat.surfaceNote("That code did not pair: ${result.reason}")
        }
    }
}
