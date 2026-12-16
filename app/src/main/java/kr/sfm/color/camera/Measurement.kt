package kr.sfm.color.camera

import kr.sfm.color.color.Rgb

/** A measurement area in portrait screen coordinates (0..1), square in screen space. */
data class Roi(val u: Double, val v: Double, val size: Double) {
    companion object {
        val CENTER = Roi(0.5, 0.5, 0.22)
    }
}

/** Raw statistics of one area. Values are linear camera values 0..1 (before calibration). */
data class AreaStats(
    val rgb: Rgb,
    /** Fraction of pixels at or near the sensor's maximum. */
    val clipFraction: Double,
    /** Spread of brightness inside the area after trimming (coefficient of variation). */
    val unevenness: Double,
    /** Fraction of small bright spots well above the median (gloss / reflections). */
    val glareFraction: Double,
    val meanLevel: Double,
    /** Spread of colour (chromaticity) inside the area: high when several colours are mixed. */
    val chromaSpread: Double = 0.0,
)

/** Turn a portrait-screen point into a normalised sensor point. */
object Geometry {
    fun portraitToSensor(u: Double, v: Double, orientation: Int): Pair<Double, Double> = when (orientation) {
        90 -> Pair(v, 1 - u)
        270 -> Pair(1 - v, u)
        180 -> Pair(1 - u, 1 - v)
        else -> Pair(u, v)
    }

    /**
     * Pixel rectangle on a sensor-oriented buffer for a screen ROI.
     * The ROI is square on screen; the screen is the sensor rotated, so the square stays square.
     */
    fun sensorRect(roi: Roi, orientation: Int, width: Int, height: Int): IntArray {
        val (cx, cy) = portraitToSensor(roi.u, roi.v, orientation)
        // ROI size is a fraction of the portrait width, which is the sensor height for 90/270.
        val shortSide = if (orientation == 90 || orientation == 270) height else width
        val half = (roi.size * shortSide / 2).coerceAtLeast(4.0)
        val x0 = (cx * width - half).toInt().coerceIn(0, width - 2)
        val y0 = (cy * height - half).toInt().coerceIn(0, height - 2)
        val x1 = (cx * width + half).toInt().coerceIn(x0 + 2, width)
        val y1 = (cy * height + half).toInt().coerceIn(y0 + 2, height)
        return intArrayOf(x0, y0, x1, y1)
    }
}

/** Robust mean: sort samples by brightness, drop the brightest and darkest 10%. */
internal object Trim {
    fun stats(
        r: FloatArray, g: FloatArray, b: FloatArray, n: Int, clipCount: Int, totalPixels: Int,
    ): AreaStats {
        if (n == 0) return AreaStats(Rgb(0.0, 0.0, 0.0), 0.0, 0.0, 0.0, 0.0, 0.0)
        val lum = FloatArray(n) { 0.2126f * r[it] + 0.7152f * g[it] + 0.0722f * b[it] }
        val order = (0 until n).sortedBy { lum[it] }
        val median = lum[order[n / 2]].toDouble()
        val lo = (n * 0.1).toInt()
        val hi = (n * 0.9).toInt().coerceAtLeast(lo + 1)
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var sl = 0.0; var sll = 0.0
        var cr = 0.0; var cg = 0.0; var crr = 0.0; var cgg = 0.0
        for (k in lo until hi) {
            val i = order[k]
            sr += r[i]; sg += g[i]; sb += b[i]
            sl += lum[i]; sll += lum[i].toDouble() * lum[i]
            val sum = (r[i] + g[i] + b[i]).toDouble().coerceAtLeast(1e-6)
            val x = r[i] / sum; val y = g[i] / sum
            cr += x; cg += y; crr += x * x; cgg += y * y
        }
        val m = (hi - lo).toDouble()
        val meanL = sl / m
        val variance = (sll / m - meanL * meanL).coerceAtLeast(0.0)
        val cm = (hi - lo).toDouble()
        val chroma = kotlin.math.sqrt(
            ((crr / cm - (cr / cm) * (cr / cm)).coerceAtLeast(0.0)) + ((cgg / cm - (cg / cm) * (cg / cm)).coerceAtLeast(0.0)),
        )
        // Gloss shows up as spots far brighter than the fabric itself, not as normal weave texture.
        var glare = 0
        if (median > 1e-6) for (i in 0 until n) if (lum[i] > median * 2.5) glare++
        return AreaStats(
            rgb = Rgb(sr / m, sg / m, sb / m),
            clipFraction = clipCount.toDouble() / totalPixels.coerceAtLeast(1),
            unevenness = if (meanL > 1e-6) kotlin.math.sqrt(variance) / meanL else 0.0,
            glareFraction = glare.toDouble() / n,
            meanLevel = meanL,
            chromaSpread = chroma,
        )
    }
}
