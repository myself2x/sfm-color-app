package kr.sfm.color.color

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** CIE L*a*b* (D50 white unless noted). */
data class Lab(val l: Double, val a: Double, val b: Double) {
    val chroma: Double get() = hypot(a, b)
    val hue: Double get() {
        val h = Math.toDegrees(atan2(b, a))
        return if (h < 0) h + 360.0 else h
    }
}

data class Xyz(val x: Double, val y: Double, val z: Double)

/** Linear RGB triple (no gamma). */
data class Rgb(val r: Double, val g: Double, val b: Double) {
    operator fun get(i: Int) = when (i) { 0 -> r; 1 -> g; else -> b }
    fun max() = maxOf(r, g, b)
}

object ColorMath {
    val D50 = Xyz(0.96422, 1.0, 0.82521)
    val D65 = Xyz(0.95047, 1.0, 1.08883)

    // linear sRGB (D65) -> XYZ D65
    private val SRGB_TO_XYZ = arrayOf(
        doubleArrayOf(0.4124564, 0.3575761, 0.1804375),
        doubleArrayOf(0.2126729, 0.7151522, 0.0721750),
        doubleArrayOf(0.0193339, 0.1191920, 0.9503041),
    )
    private val XYZ_TO_SRGB = arrayOf(
        doubleArrayOf(3.2404542, -1.5371385, -0.4985314),
        doubleArrayOf(-0.9692660, 1.8760108, 0.0415560),
        doubleArrayOf(0.0556434, -0.2040259, 1.0572252),
    )
    // Bradford chromatic adaptation D50 -> D65 and back
    private val BRADFORD_D50_TO_D65 = arrayOf(
        doubleArrayOf(0.9555766, -0.0230393, 0.0631636),
        doubleArrayOf(-0.0282895, 1.0099416, 0.0210077),
        doubleArrayOf(0.0122982, -0.0204830, 1.3299098),
    )
    private val BRADFORD_D65_TO_D50 = arrayOf(
        doubleArrayOf(1.0478112, 0.0228866, -0.0501270),
        doubleArrayOf(0.0295424, 0.9904844, -0.0170491),
        doubleArrayOf(-0.0092345, 0.0150436, 0.7521316),
    )

    fun mul(m: Array<DoubleArray>, v: DoubleArray) = doubleArrayOf(
        m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
        m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
        m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2],
    )

    fun srgbDecode(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    fun srgbEncode(c: Double): Double {
        val v = c.coerceIn(0.0, 1.0)
        return if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
    }

    fun linearSrgbToXyzD50(rgb: Rgb): Xyz {
        val d65 = mul(SRGB_TO_XYZ, doubleArrayOf(rgb.r, rgb.g, rgb.b))
        val d50 = mul(BRADFORD_D65_TO_D50, d65)
        return Xyz(d50[0], d50[1], d50[2])
    }

    fun xyzD50ToLinearSrgb(xyz: Xyz): Rgb {
        val d65 = mul(BRADFORD_D50_TO_D65, doubleArrayOf(xyz.x, xyz.y, xyz.z))
        val rgb = mul(XYZ_TO_SRGB, d65)
        return Rgb(rgb[0], rgb[1], rgb[2])
    }

    private fun f(t: Double): Double {
        val d = 6.0 / 29.0
        return if (t > d * d * d) cbrt(t) else t / (3 * d * d) + 4.0 / 29.0
    }

    private fun fInv(t: Double): Double {
        val d = 6.0 / 29.0
        return if (t > d) t * t * t else 3 * d * d * (t - 4.0 / 29.0)
    }

    fun xyzToLab(xyz: Xyz, white: Xyz = D50): Lab {
        val fx = f(xyz.x / white.x)
        val fy = f(xyz.y / white.y)
        val fz = f(xyz.z / white.z)
        return Lab(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz))
    }

    fun labToXyz(lab: Lab, white: Xyz = D50): Xyz {
        val fy = (lab.l + 16) / 116
        val fx = fy + lab.a / 500
        val fz = fy - lab.b / 200
        return Xyz(white.x * fInv(fx), white.y * fInv(fy), white.z * fInv(fz))
    }

    /** Linear-light Y for an L* value. */
    fun lToY(l: Double): Double = fInv((l + 16) / 116)

    /** 8-bit sRGB from Lab(D50). */
    fun labToSrgb8(lab: Lab): IntArray {
        val lin = xyzD50ToLinearSrgb(labToXyz(lab))
        return intArrayOf(
            (srgbEncode(lin.r) * 255).roundToInt(),
            (srgbEncode(lin.g) * 255).roundToInt(),
            (srgbEncode(lin.b) * 255).roundToInt(),
        )
    }

    fun srgb8ToLab(r: Int, g: Int, b: Int): Lab {
        val lin = Rgb(srgbDecode(r / 255.0), srgbDecode(g / 255.0), srgbDecode(b / 255.0))
        return xyzToLab(linearSrgbToXyzD50(lin))
    }

    /** True if the Lab colour can't be shown exactly in sRGB (clipped for display). */
    fun outOfSrgb(lab: Lab): Boolean {
        val lin = xyzD50ToLinearSrgb(labToXyz(lab))
        val e = 0.002
        return lin.r < -e || lin.g < -e || lin.b < -e || lin.r > 1 + e || lin.g > 1 + e || lin.b > 1 + e
    }

    fun hex(rgb8: IntArray): String =
        "#%02X%02X%02X".format(rgb8[0].coerceIn(0, 255), rgb8[1].coerceIn(0, 255), rgb8[2].coerceIn(0, 255))

    fun deltaE76(a: Lab, b: Lab): Double {
        val dl = a.l - b.l; val da = a.a - b.a; val db = a.b - b.b
        return sqrt(dl * dl + da * da + db * db)
    }

    /** CIEDE2000 colour difference. */
    fun deltaE2000(lab1: Lab, lab2: Lab): Double {
        val l1 = lab1.l; val a1 = lab1.a; val b1 = lab1.b
        val l2 = lab2.l; val a2 = lab2.a; val b2 = lab2.b
        val c1 = hypot(a1, b1); val c2 = hypot(a2, b2)
        val cBar = (c1 + c2) / 2
        val g = 0.5 * (1 - sqrt(cBar.pow(7) / (cBar.pow(7) + 25.0.pow(7))))
        val a1p = (1 + g) * a1; val a2p = (1 + g) * a2
        val c1p = hypot(a1p, b1); val c2p = hypot(a2p, b2)
        fun hp(a: Double, b: Double): Double {
            if (a == 0.0 && b == 0.0) return 0.0
            val h = Math.toDegrees(atan2(b, a))
            return if (h < 0) h + 360 else h
        }
        val h1p = hp(a1p, b1); val h2p = hp(a2p, b2)
        val dLp = l2 - l1
        val dCp = c2p - c1p
        var dhp = 0.0
        if (c1p * c2p != 0.0) {
            dhp = h2p - h1p
            if (dhp > 180) dhp -= 360 else if (dhp < -180) dhp += 360
        }
        val dHp = 2 * sqrt(c1p * c2p) * sin(Math.toRadians(dhp / 2))
        val lBarP = (l1 + l2) / 2
        val cBarP = (c1p + c2p) / 2
        var hBarP = h1p + h2p
        if (c1p * c2p != 0.0) {
            hBarP = if (abs(h1p - h2p) <= 180) (h1p + h2p) / 2
            else if (h1p + h2p < 360) (h1p + h2p + 360) / 2 else (h1p + h2p - 360) / 2
        }
        val t = 1 - 0.17 * cos(Math.toRadians(hBarP - 30)) + 0.24 * cos(Math.toRadians(2 * hBarP)) +
            0.32 * cos(Math.toRadians(3 * hBarP + 6)) - 0.20 * cos(Math.toRadians(4 * hBarP - 63))
        val dTheta = 30 * exp(-((hBarP - 275) / 25).pow(2))
        val rc = 2 * sqrt(cBarP.pow(7) / (cBarP.pow(7) + 25.0.pow(7)))
        val sl = 1 + (0.015 * (lBarP - 50).pow(2)) / sqrt(20 + (lBarP - 50).pow(2))
        val sc = 1 + 0.045 * cBarP
        val sh = 1 + 0.015 * cBarP * t
        val rt = -sin(Math.toRadians(2 * dTheta)) * rc
        return sqrt(
            (dLp / sl).pow(2) + (dCp / sc).pow(2) + (dHp / sh).pow(2) + rt * (dCp / sc) * (dHp / sh)
        )
    }
}
