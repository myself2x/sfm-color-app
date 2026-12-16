package kr.sfm.color.camera

import android.media.Image
import kotlin.math.sqrt
import kr.sfm.color.color.ColorMath

/** A small processed (preview) frame used for live readings, stability and warnings. */
class YuvFrame(
    val width: Int,
    val height: Int,
    private val y: ByteArray,
    private val u: ByteArray,
    private val v: ByteArray,
    /** Whether the camera applied the standard sRGB tone curve (so we can undo it exactly). */
    private val srgbCurve: Boolean,
) {
    private fun lum(x: Int, yy: Int) = y[yy * width + x].toInt() and 0xFF

    private fun rgbAt(x: Int, yy: Int, out: FloatArray): Boolean {
        val yv = lum(x, yy).toFloat()
        val ci = (yy / 2) * (width / 2) + (x / 2)
        val cb = (u[ci].toInt() and 0xFF) - 128f
        val cr = (v[ci].toInt() and 0xFF) - 128f
        val r = yv + 1.402f * cr
        val g = yv - 0.344136f * cb - 0.714136f * cr
        val b = yv + 1.772f * cb
        val clipped = r >= 250f || g >= 250f || b >= 250f
        out[0] = decode(r / 255f); out[1] = decode(g / 255f); out[2] = decode(b / 255f)
        return clipped
    }

    private fun decode(c: Float): Float {
        val v = c.coerceIn(0f, 1f).toDouble()
        // Without a known curve, the phone's output is close to sRGB anyway.
        return ColorMath.srgbDecode(v).toFloat().let { if (srgbCurve) it else it }
    }

    fun area(roi: Roi, orientation: Int): AreaStats {
        val rect = Geometry.sensorRect(roi, orientation, width, height)
        val w = rect[2] - rect[0]; val h = rect[3] - rect[1]
        var step = 1
        while ((w / step) * (h / step) > 12_000) step++
        val cap = (w / step + 1) * (h / step + 1)
        val rs = FloatArray(cap); val gs = FloatArray(cap); val bs = FloatArray(cap)
        val tmp = FloatArray(3)
        var n = 0; var clip = 0
        var yy = rect[1]
        while (yy < rect[3]) {
            var x = rect[0]
            while (x < rect[2]) {
                if (rgbAt(x, yy, tmp)) clip++
                rs[n] = tmp[0]; gs[n] = tmp[1]; bs[n] = tmp[2]; n++
                x += step
            }
            yy += step
        }
        return Trim.stats(rs, gs, bs, n, clip, n)
    }

    /**
     * Banding from flickering light: horizontal stripes appear as a ripple in row brightness
     * along the sensor's readout direction (sensor rows). Returns ripple / mean.
     */
    fun banding(): Double {
        val x0 = width * 2 / 5; val x1 = width * 3 / 5
        val rows = DoubleArray(height)
        for (yy in 0 until height) {
            var s = 0
            for (x in x0 until x1) s += lum(x, yy)
            rows[yy] = s.toDouble() / (x1 - x0)
        }
        val win = (height / 12).coerceAtLeast(9)
        var sum = 0.0; var sq = 0.0; var count = 0; var mean = 0.0
        for (yy in win until height - win) {
            var local = 0.0
            for (k in -win..win) local += rows[yy + k]
            local /= (2 * win + 1)
            val d = rows[yy] - local
            sq += d * d; sum += rows[yy]; count++
        }
        if (count == 0) return 0.0
        mean = sum / count
        return if (mean < 8) 0.0 else sqrt(sq / count) / mean
    }

    /** Mean brightness of each sensor row in the central band, divided by the overall mean. */
    fun rowProfile(): DoubleArray {
        val x0 = width * 2 / 5; val x1 = width * 3 / 5
        val rows = DoubleArray(height)
        var total = 0.0
        for (yy in 0 until height) {
            var sum = 0
            for (x in x0 until x1) sum += lum(x, yy)
            rows[yy] = sum.toDouble() / (x1 - x0)
            total += rows[yy]
        }
        val mean = total / height
        if (mean < 8) return DoubleArray(0)
        for (i in rows.indices) rows[i] /= mean
        return rows
    }

    companion object {
        fun from(image: Image, srgbCurve: Boolean): YuvFrame {
            val w = image.width; val h = image.height
            val yp = image.planes[0]; val up = image.planes[1]; val vp = image.planes[2]
            val ya = ByteArray(w * h)
            val yb = yp.buffer
            for (r in 0 until h) {
                yb.position(r * yp.rowStride)
                yb.get(ya, r * w, w)
            }
            val cw = w / 2; val chh = h / 2
            val ua = ByteArray(cw * chh); val va = ByteArray(cw * chh)
            val ub = up.buffer; val vb = vp.buffer
            for (r in 0 until chh) for (c in 0 until cw) {
                ua[r * cw + c] = ub.get(r * up.rowStride + c * up.pixelStride)
                va[r * cw + c] = vb.get(r * vp.rowStride + c * vp.pixelStride)
            }
            return YuvFrame(w, h, ya, ua, va, srgbCurve)
        }
    }
}
