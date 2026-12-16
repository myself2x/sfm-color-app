package kr.sfm.color.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceTransform
import android.util.Range
import android.util.Size
import android.view.SurfaceHolder
import kotlin.math.abs

/** What the phone's main back camera can do, read once at start. */
data class DeviceInfo(
    val cameraId: String,
    val hardwareLevel: Int,
    val manualSensor: Boolean,
    val manualPost: Boolean,
    val raw: Boolean,
    val lensShadingMap: Boolean,
    val sRgbToneCurve: Boolean,
    val noiseOff: Boolean,
    val edgeOff: Boolean,
    val isoRange: Range<Int>?,
    val exposureRange: Range<Long>?,
    val minFocusDistance: Float,
    val sensorOrientation: Int,
    val previewSize: Size,
    val analysisSize: Size,
    val rawSize: Size?,
    val cfa: Int,
    val whiteLevel: Int,
    val blackLevels: IntArray,
    /** Camera RGB (white balanced) -> XYZ D50, row-major 3x3. */
    val forwardMatrix: Array<DoubleArray>?,
) {
    /** Accuracy tier shown to the user. */
    val tier: Tier
        get() = when {
            raw && forwardMatrix != null && manualSensor -> Tier.BEST
            manualSensor && manualPost -> Tier.HIGH
            else -> Tier.BASIC
        }

    val hardwareLevelLabel: String
        get() = when (hardwareLevel) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "LEGACY"
        }

    enum class Tier(val label: String, val note: String) {
        BEST("최상", "RAW + 제조사 색 행렬"),
        HIGH("높음", "폰 보정 끄기"),
        BASIC("기본", "자동 처리"),
    }

    companion object {
        fun read(context: Context): DeviceInfo? {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: return null
            val ch = manager.getCameraCharacteristics(id)
            val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
            val manualSensor = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
            val manualPost = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in caps
            val rawCap = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!

            val rawSizes = if (rawCap) map.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty() else emptyList()
            val rawSize = rawSizes.maxByOrNull { it.width.toLong() * it.height }

            val previewSizes = map.getOutputSizes(SurfaceHolder::class.java)?.toList().orEmpty()
            val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            val targetRatio = rawSize?.let { it.width.toDouble() / it.height } ?: (4.0 / 3.0)
            fun ratioOk(s: Size) = abs(s.width.toDouble() / s.height - targetRatio) < 0.02
            // Preview streams must stay within 1920x1080 so preview + analysis + RAW is a guaranteed combination.
            val preview = previewSizes.filter { ratioOk(it) && it.width <= 1440 && it.height <= 1080 }
                .maxByOrNull { it.width * it.height }
                ?: previewSizes.minByOrNull { abs(it.width - 1440) } ?: Size(1440, 1080)
            val analysis = yuvSizes.filter { ratioOk(it) && it.width >= 600 }
                .minByOrNull { it.width * it.height }
                ?: yuvSizes.minByOrNull { abs(it.width - 640) } ?: Size(640, 480)

            val shadingModes = ch.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES)
                ?.toSet() ?: emptySet()
            val toneModes = ch.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.toSet() ?: emptySet()
            val nrModes = ch.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toSet() ?: emptySet()
            val edgeModes = ch.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toSet() ?: emptySet()

            val black = ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { p ->
                intArrayOf(p.getOffsetForIndex(0, 0), p.getOffsetForIndex(1, 0), p.getOffsetForIndex(0, 1), p.getOffsetForIndex(1, 1))
            } ?: intArrayOf(64, 64, 64, 64)

            return DeviceInfo(
                cameraId = id,
                hardwareLevel = ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) ?: 2,
                manualSensor = manualSensor,
                manualPost = manualPost,
                raw = rawCap && rawSize != null,
                lensShadingMap = CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON in shadingModes,
                sRgbToneCurve = CameraMetadata.TONEMAP_MODE_PRESET_CURVE in toneModes,
                noiseOff = CameraMetadata.NOISE_REDUCTION_MODE_OFF in nrModes,
                edgeOff = CameraMetadata.EDGE_MODE_OFF in edgeModes,
                isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
                exposureRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
                minFocusDistance = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                previewSize = preview,
                analysisSize = analysis,
                rawSize = rawSize,
                cfa = ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: 0,
                whiteLevel = ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: 1023,
                blackLevels = black,
                forwardMatrix = pickForwardMatrix(ch),
            )
        }

        private fun toMatrix(t: ColorSpaceTransform?): Array<DoubleArray>? {
            t ?: return null
            return Array(3) { row -> DoubleArray(3) { col -> t.getElement(col, row).toDouble() } }
        }

        /** Prefer the matrix calibrated for daylight (D65/D55/D50), which fits a 5500K lamp. */
        private fun pickForwardMatrix(ch: CameraCharacteristics): Array<DoubleArray>? {
            val m1 = toMatrix(ch.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1))
            val m2 = toMatrix(ch.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2))
            val i1 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)
            val i2 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.toInt()
            val daylight = setOf(
                CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65,
                CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55,
                CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50,
                CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT,
                CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FINE_WEATHER,
            )
            return when {
                m2 != null && i2 != null && i2 in daylight -> m2
                m1 != null && i1 != null && i1 in daylight -> m1
                else -> m2 ?: m1
            }
        }
    }
}
