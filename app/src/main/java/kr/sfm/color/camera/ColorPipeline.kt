package kr.sfm.color.camera

import android.graphics.Color
import kr.sfm.color.color.Calibration
import kr.sfm.color.color.ColorMath
import kr.sfm.color.color.Lab
import kr.sfm.color.color.Rgb
import kr.sfm.color.color.Xyz

/**
 * Turns camera numbers into colour.
 * RAW path: shading-corrected camera RGB -> 3-point fit (white balance, exposure, flare) -> forward matrix -> XYZ D50.
 * Preview path: decoded sRGB from the phone -> 3-point fit -> treated as linear sRGB.
 */
class ColorPipeline(private val info: DeviceInfo, private val cal: Calibration?) {

    val calibrated get() = cal != null
    val rawCalibrated get() = cal?.raw != null

    /** White-balanced linear reflectance from RAW camera values. */
    fun rawBalanced(cam: Rgb, neutral: Rgb?): Rgb {
        cal?.raw?.let { return it.apply(cam) }
        // Not calibrated: use the camera's own white point guess, no exposure correction.
        val n = neutral ?: Rgb(1.0, 1.0, 1.0)
        return Rgb(cam.r / n.r.coerceAtLeast(1e-6), cam.g / n.g.coerceAtLeast(1e-6), cam.b / n.b.coerceAtLeast(1e-6))
    }

    fun rawToXyz(balanced: Rgb): Xyz {
        val m = info.forwardMatrix ?: return ColorMath.linearSrgbToXyzD50(balanced)
        val v = ColorMath.mul(m, doubleArrayOf(balanced.r, balanced.g, balanced.b))
        return Xyz(v[0], v[1], v[2])
    }

    fun rawToLab(cam: Rgb, neutral: Rgb?): Lab = ColorMath.xyzToLab(rawToXyz(rawBalanced(cam, neutral)))

    fun previewToLab(rgb: Rgb): Lab {
        val lin = cal?.preview?.apply(rgb) ?: rgb
        return ColorMath.xyzToLab(ColorMath.linearSrgbToXyzD50(lin))
    }

    /** Packed ARGB for drawing a RAW photo on screen. */
    fun rawPixelToArgb(neutral: Rgb?): (Float, Float, Float) -> Int {
        val fit = cal?.raw
        val m = info.forwardMatrix
        val n = neutral ?: Rgb(1.0, 1.0, 1.0)
        // Uncalibrated pictures are brightened so the scene's white sits near the top.
        return { r, g, b ->
            val bal = if (fit != null) fit.apply(Rgb(r.toDouble(), g.toDouble(), b.toDouble()))
            else Rgb(r / n.r * 2.5, g / n.g * 2.5, b / n.b * 2.5)
            val xyz = if (m != null) ColorMath.mul(m, doubleArrayOf(bal.r, bal.g, bal.b))
            else ColorMath.linearSrgbToXyzD50(bal).let { doubleArrayOf(it.x, it.y, it.z) }
            val lin = ColorMath.xyzD50ToLinearSrgb(Xyz(xyz[0], xyz[1], xyz[2]))
            Color.rgb(
                (ColorMath.srgbEncode(lin.r) * 255).toInt(),
                (ColorMath.srgbEncode(lin.g) * 255).toInt(),
                (ColorMath.srgbEncode(lin.b) * 255).toInt(),
            )
        }
    }
}
