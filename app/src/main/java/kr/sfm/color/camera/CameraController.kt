package kr.sfm.color.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Camera settings chosen by the user. Exposure values only apply when the phone allows manual control. */
data class CamSettings(
    val manualExposure: Boolean = true,
    val iso: Int = 100,
    val exposureNs: Long = 16_666_667L,
    val awbMode: Int = CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
    val manualFocus: Boolean = false,
    val focusDiopters: Float = 3f,
    /** Let the phone handle exposure, white balance and image processing like its own camera app. */
    val phoneAuto: Boolean = false,
) {
    companion object {
        /** Shutter times that stay in step with 60 Hz mains lighting (light flickers at 120 Hz). */
        val FLICKER_SAFE = listOf(
            33_333_333L to "1/30",
            16_666_667L to "1/60",
            8_333_333L to "1/120",
        )

        fun shutterLabel(ns: Long): String {
            FLICKER_SAFE.firstOrNull { kotlin.math.abs(it.first - ns) < ns * 0.03 }?.let { return it.second }
            return if (ns >= 1_000_000_000L) "%.1fs".format(ns / 1e9) else "1/" + (1e9 / ns).toInt()
        }

        fun isFlickerSafe(ns: Long) = FLICKER_SAFE.any { kotlin.math.abs(it.first - ns) < ns * 0.03 }
    }
}

/** What the camera actually used for the latest preview frame. */
data class LiveMeta(
    val iso: Int = 0,
    val exposureNs: Long = 0,
    val focusDiopters: Float = 0f,
    val afLocked: Boolean = false,
)

@SuppressLint("MissingPermission")
class CameraController(private val context: Context, val info: DeviceInfo) {
    private val tag = "SFMCamera"
    private val thread = HandlerThread("sfm-camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var yuvReader: ImageReader? = null
    private var rawReader: ImageReader? = null

    private val _yuv = MutableStateFlow<YuvFrame?>(null)
    val yuv: StateFlow<YuvFrame?> = _yuv
    private val _meta = MutableStateFlow(LiveMeta())
    val meta: StateFlow<LiveMeta> = _meta
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    var settings: CamSettings = CamSettings()
        private set
    private var afLocked = false
    private var lastYuvAt = 0L

    // RAW pairing (camera thread only)
    private val rawImages = HashMap<Long, Image>()
    private val rawResults = HashMap<Long, TotalCaptureResult>()
    private var rawSink: Channel<RawFrame>? = null

    fun openIfNeeded(onOpened: () -> Unit = {}) {
        if (device != null) { onOpened(); return }
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            manager.openCamera(info.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    previewSurface?.let { createSession(it) }
                    onOpened()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close(); device = null; session = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    _error.value = "카메라를 열 수 없어요 (오류 $error). 다른 앱이 카메라를 쓰고 있는지 확인하세요."
                    camera.close(); device = null; session = null
                }
            }, handler)
        } catch (e: Exception) {
            _error.value = "카메라를 열 수 없어요: ${e.message}"
        }
    }

    fun attachPreview(surface: Surface) {
        previewSurface = surface
        if (device == null) openIfNeeded() else handler.post { createSession(surface) }
    }

    fun detachPreview() {
        previewSurface = null
        handler.post {
            try { session?.close() } catch (_: Exception) {}
            session = null
        }
    }

    fun close() {
        handler.post {
            try { session?.close() } catch (_: Exception) {}
            session = null
            device?.close(); device = null
            yuvReader?.close(); yuvReader = null
            rawReader?.close(); rawReader = null
        }
    }

    fun release() {
        close()
        thread.quitSafely()
    }

    private fun ensureReaders() {
        if (yuvReader == null) {
            val s = info.analysisSize
            yuvReader = ImageReader.newInstance(s.width, s.height, ImageFormat.YUV_420_888, 3).apply {
                setOnImageAvailableListener({ r ->
                    val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastYuvAt >= 60) {
                            lastYuvAt = now
                            _yuv.value = YuvFrame.from(img, info.sRgbToneCurve)
                        }
                    } catch (e: Exception) {
                        Log.w(tag, "yuv", e)
                    } finally {
                        img.close()
                    }
                }, handler)
            }
        }
        if (rawReader == null && info.raw && info.rawSize != null) {
            val s = info.rawSize
            rawReader = ImageReader.newInstance(s.width, s.height, ImageFormat.RAW_SENSOR, 4).apply {
                setOnImageAvailableListener({ r ->
                    val img = r.acquireNextImage() ?: return@setOnImageAvailableListener
                    rawImages[img.timestamp] = img
                    tryPairRaw(img.timestamp)
                }, handler)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createSession(surface: Surface) {
        val dev = device ?: return
        ensureReaders()
        try { session?.close() } catch (_: Exception) {}
        val outputs = mutableListOf(surface, yuvReader!!.surface)
        rawReader?.let { outputs += it.surface }
        try {
            dev.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    startRepeating()
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    _error.value = "카메라 화면을 준비하지 못했어요. 앱을 다시 열어 주세요."
                }
            }, handler)
        } catch (e: Exception) {
            _error.value = "카메라 화면을 준비하지 못했어요: ${e.message}"
        }
    }

    private fun applyCommon(b: CaptureRequest.Builder, forRaw: Boolean) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        if (settings.phoneAuto) {
            // Same look as the phone's own camera: automatic exposure, white balance and processing.
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            b.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (afLocked) CameraMetadata.CONTROL_AF_MODE_AUTO else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            )
            return
        }
        val manual = settings.manualExposure && info.manualSensor
        if (manual) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, clampIso(settings.iso))
            val exp = clampExposure(settings.exposureNs)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(exp, 33_333_333L))
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ)
            if (forRaw && info.manualSensor && _meta.value.iso > 0) {
                // Freeze the exposure the preview settled on so the RAW frame matches it.
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, _meta.value.iso)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, _meta.value.exposureNs)
            }
        }
        b.set(CaptureRequest.CONTROL_AWB_MODE, settings.awbMode)
        if (settings.manualFocus && info.minFocusDistance > 0f) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, settings.focusDiopters.coerceIn(0f, info.minFocusDistance))
        } else if (afLocked) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        }
        if (!forRaw) {
            if (info.noiseOff) b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            if (info.edgeOff) b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF)
            if (info.sRgbToneCurve) {
                b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_PRESET_CURVE)
                b.set(CaptureRequest.TONEMAP_PRESET_CURVE, CameraMetadata.TONEMAP_PRESET_CURVE_SRGB)
            }
        } else if (info.lensShadingMap) {
            b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        }
    }

    private fun clampIso(iso: Int) = info.isoRange?.let { iso.coerceIn(it.lower, it.upper) } ?: iso
    private fun clampExposure(ns: Long) = info.exposureRange?.let { ns.coerceIn(it.lower, it.upper) } ?: ns

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            _meta.value = LiveMeta(
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
                exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L,
                focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f,
                afLocked = afLocked || settings.manualFocus,
            )
        }
    }

    private fun startRepeating() {
        val s = session ?: return
        val dev = device ?: return
        val surface = previewSurface ?: return
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(surface)
            b.addTarget(yuvReader!!.surface)
            applyCommon(b, forRaw = false)
            s.setRepeatingRequest(b.build(), previewCallback, handler)
        } catch (e: Exception) {
            Log.w(tag, "repeat", e)
        }
    }

    fun updateSettings(newSettings: CamSettings) {
        settings = newSettings
        handler.post { startRepeating() }
    }

    /** Focus once, then hold that focus. */
    fun lockFocus() {
        handler.post {
            val s = session ?: return@post
            val dev = device ?: return@post
            val surface = previewSurface ?: return@post
            try {
                afLocked = true
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                b.addTarget(surface)
                applyCommon(b, forRaw = false)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, handler)
                startRepeating()
            } catch (e: Exception) {
                Log.w(tag, "af", e)
            }
        }
    }

    fun unlockFocus() {
        afLocked = false
        handler.post { startRepeating() }
    }

    private fun tryPairRaw(ts: Long) {
        val img = rawImages[ts] ?: return
        val res = rawResults[ts] ?: return
        rawImages.remove(ts); rawResults.remove(ts)
        val sink = rawSink
        try {
            if (sink != null) sink.trySend(RawFrame.from(img, res, info))
        } catch (e: Exception) {
            Log.w(tag, "raw", e)
        } finally {
            img.close()
        }
        // Drop anything stale so the reader never runs out of buffers.
        val old = rawImages.keys.filter { it < ts }
        old.forEach { rawImages.remove(it)?.close() }
        rawResults.keys.filter { it < ts }.forEach { rawResults.remove(it) }
    }

    /** Take [count] RAW frames with the current settings. Returns an empty list without RAW support. */
    suspend fun captureRaw(count: Int = 3): List<RawFrame> {
        val reader = rawReader ?: return emptyList()
        val channel = Channel<RawFrame>(count)
        val started = CompletableDeferred<Boolean>()
        handler.post {
            val s = session
            val dev = device
            if (s == null || dev == null) { started.complete(false); return@post }
            try {
                rawSink = channel
                val list = (0 until count).map {
                    val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                    b.addTarget(reader.surface)
                    applyCommon(b, forRaw = true)
                    b.build()
                }
                s.captureBurst(list, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(cs: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        val ts = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
                        rawResults[ts] = result
                        tryPairRaw(ts)
                    }
                }, handler)
                started.complete(true)
            } catch (e: Exception) {
                Log.w(tag, "burst", e)
                started.complete(false)
            }
        }
        if (!started.await()) return emptyList()
        val frames = mutableListOf<RawFrame>()
        withTimeoutOrNull(4000L) {
            repeat(count) { frames += channel.receive() }
        }
        handler.post { if (rawSink === channel) rawSink = null }
        return frames
    }
}
