package kr.sfm.color.camera

import android.graphics.Bitmap
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import java.nio.ByteOrder
import kr.sfm.color.color.Rgb

/**
 * A copy of one RAW_SENSOR frame plus the metadata needed to read colour from it.
 * Pixel values stay untouched; black level, white level and lens shading are applied on read.
 */
class RawFrame(
    val width: Int,
    val height: Int,
    private val data: ShortArray,
    private val cfa: Int,
    /** Black level for (row%2)*2 + (col%2). */
    private val black: FloatArray,
    private val white: Float,
    /** Lens shading gains [channel R,Geven,Godd,B][row][col], or null. */
    private val shading: Array<Array<FloatArray>>?,
    val asShotNeutral: Rgb?,
    val iso: Int,
    val exposureNs: Long,
    val timestamp: Long,
) {
    val hasShading get() = shading != null

    /** 0 = R, 1 = G, 2 = B for a pixel position. */
    private fun channelAt(x: Int, y: Int): Int {
        val r = y and 1
        val c = x and 1
        return when (cfa) {
            0 -> if (r == 0) (if (c == 0) 0 else 1) else (if (c == 0) 1 else 2) // RGGB
            1 -> if (r == 0) (if (c == 0) 1 else 0) else (if (c == 0) 2 else 1) // GRBG
            2 -> if (r == 0) (if (c == 0) 1 else 2) else (if (c == 0) 0 else 1) // GBRG
            else -> if (r == 0) (if (c == 0) 2 else 1) else (if (c == 0) 1 else 0) // BGGR
        }
    }

    /** Shading gain for one colour (0 R, 1 G, 2 B) at a normalised sensor point. */
    fun shadingGain(channel: Int, nx: Double, ny: Double): Float {
        val s = shading ?: return 1f
        val rows = s[0].size
        val cols = s[0][0].size
        val fx = (nx * (cols - 1)).coerceIn(0.0, (cols - 1).toDouble())
        val fy = (ny * (rows - 1)).coerceIn(0.0, (rows - 1).toDouble())
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val x1 = (x0 + 1).coerceAtMost(cols - 1); val y1 = (y0 + 1).coerceAtMost(rows - 1)
        val tx = (fx - x0).toFloat(); val ty = (fy - y0).toFloat()
        fun at(ch: Int): Float {
            val m = s[ch]
            val top = m[y0][x0] * (1 - tx) + m[y0][x1] * tx
            val bot = m[y1][x0] * (1 - tx) + m[y1][x1] * tx
            return top * (1 - ty) + bot * ty
        }
        return when (channel) {
            0 -> at(0)
            1 -> (at(1) + at(2)) / 2f
            else -> at(3)
        }
    }

    private fun value(x: Int, y: Int): Float {
        val raw = (data[y * width + x].toInt() and 0xFFFF).toFloat()
        val bl = black[((y and 1) shl 1) or (x and 1)]
        return ((raw - bl) / (white - bl)).coerceAtLeast(0f)
    }

    private fun isClipped(x: Int, y: Int): Boolean =
        (data[y * width + x].toInt() and 0xFFFF) >= white * 0.97f

    /** Average one 2x2 colour quad starting at even (x, y). Returns r, g, b. */
    private fun quad(x: Int, y: Int, out: FloatArray) {
        var r = 0f; var g = 0f; var b = 0f; var gn = 0
        for (dy in 0..1) for (dx in 0..1) {
            val v = value(x + dx, y + dy)
            when (channelAt(x + dx, y + dy)) {
                0 -> r += v
                1 -> { g += v; gn++ }
                else -> b += v
            }
        }
        out[0] = r; out[1] = if (gn > 0) g / gn else g; out[2] = b
    }

    fun area(roi: Roi, orientation: Int): AreaStats {
        val rect = Geometry.sensorRect(roi, orientation, width, height)
        val x0 = rect[0] and 1.inv(); val y0 = rect[1] and 1.inv()
        val x1 = rect[2]; val y1 = rect[3]
        // Keep the work bounded: sample at most ~40k quads.
        val quadsW = ((x1 - x0) / 2).coerceAtLeast(1)
        val quadsH = ((y1 - y0) / 2).coerceAtLeast(1)
        var step = 1
        while ((quadsW / step) * (quadsH / step) > 40_000) step++
        val cap = (quadsW / step + 1) * (quadsH / step + 1)
        val rs = FloatArray(cap); val gs = FloatArray(cap); val bs = FloatArray(cap)
        val tmp = FloatArray(3)
        var n = 0; var clip = 0; var px = 0
        var y = y0
        while (y + 1 < y1) {
            var x = x0
            while (x + 1 < x1) {
                quad(x, y, tmp)
                rs[n] = tmp[0]; gs[n] = tmp[1]; bs[n] = tmp[2]; n++
                for (dy in 0..1) for (dx in 0..1) { px++; if (isClipped(x + dx, y + dy)) clip++ }
                x += 2 * step
            }
            y += 2 * step
        }
        val st = Trim.stats(rs, gs, bs, n, clip, px)
        val cx = (x0 + x1) / 2.0 / width
        val cy = (y0 + y1) / 2.0 / height
        val c = st.rgb
        return st.copy(
            rgb = Rgb(
                c.r * shadingGain(0, cx, cy),
                c.g * shadingGain(1, cx, cy),
                c.b * shadingGain(2, cx, cy),
            ),
        )
    }

    /**
     * Render a portrait preview bitmap. [toSrgb] turns shading-corrected camera RGB into packed ARGB.
     */
    fun render(outWidth: Int, orientation: Int, toSrgb: (Float, Float, Float) -> Int): Bitmap {
        val portraitW = if (orientation == 90 || orientation == 270) height else width
        val portraitH = if (orientation == 90 || orientation == 270) width else height
        val outH = (outWidth.toLong() * portraitH / portraitW).toInt()
        val pixels = IntArray(outWidth * outH)
        val tmp = FloatArray(3)
        // Shading gains on a coarse grid to keep rendering fast.
        for (py in 0 until outH) {
            val v = (py + 0.5) / outH
            for (px in 0 until outWidth) {
                val u = (px + 0.5) / outWidth
                val (nx, ny) = Geometry.portraitToSensor(u, v, orientation)
                val sx = ((nx * width).toInt() and 1.inv()).coerceIn(0, width - 2)
                val sy = ((ny * height).toInt() and 1.inv()).coerceIn(0, height - 2)
                quad(sx, sy, tmp)
                val gr = if (shading != null) shadingGain(0, nx, ny) else 1f
                val gg = if (shading != null) shadingGain(1, nx, ny) else 1f
                val gb = if (shading != null) shadingGain(2, nx, ny) else 1f
                pixels[py * outWidth + px] = toSrgb(tmp[0] * gr, tmp[1] * gg, tmp[2] * gb)
            }
        }
        return Bitmap.createBitmap(pixels, outWidth, outH, Bitmap.Config.ARGB_8888)
    }

    companion object {
        fun from(image: Image, result: TotalCaptureResult?, info: DeviceInfo): RawFrame {
            val plane = image.planes[0]
            val buf = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val w = image.width
            val h = image.height
            val rowStride = plane.rowStride
            val data = ShortArray(w * h)
            val row = ByteArray(rowStride)
            if (rowStride == w * 2 && buf.remaining() >= w * h * 2) {
                buf.asShortBuffer().get(data)
            } else for (y in 0 until h) {
                buf.position(y * rowStride)
                val len = minOf(rowStride, buf.remaining())
                buf.get(row, 0, len)
                val base = y * w
                for (x in 0 until w) {
                    val i = x * 2
                    if (i + 1 < len) {
                        data[base + x] = ((row[i].toInt() and 0xFF) or ((row[i + 1].toInt() and 0xFF) shl 8)).toShort()
                    }
                }
            }
            val dyn = result?.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)
            val black = if (dyn != null && dyn.size >= 4) dyn else info.blackLevels.map { it.toFloat() }.toFloatArray()
            val white = (result?.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL) ?: info.whiteLevel).toFloat()
            val map = result?.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP)
            val shading = map?.let { m ->
                Array(4) { ch -> Array(m.rowCount) { r -> FloatArray(m.columnCount) { c -> m.getGainFactor(ch, c, r) } } }
            }
            val neutral = result?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)?.let {
                Rgb(it[0].toDouble(), it[1].toDouble(), it[2].toDouble())
            }
            return RawFrame(
                width = w, height = h, data = data, cfa = info.cfa,
                black = black, white = white, shading = shading, asShotNeutral = neutral,
                iso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
                exposureNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L,
                timestamp = image.timestamp,
            )
        }
    }
}
