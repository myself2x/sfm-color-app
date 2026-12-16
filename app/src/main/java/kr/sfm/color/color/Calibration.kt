package kr.sfm.color.color

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** target = a * measured + b, for one colour channel in linear light. */
data class ChannelFit(val a: Double, val b: Double) {
    fun apply(v: Double) = a * v + b
    fun toJson() = JSONArray().put(a).put(b)

    companion object {
        fun fromJson(arr: JSONArray) = ChannelFit(arr.getDouble(0), arr.getDouble(1))

        /** Least-squares line through (measured, target) points. One point -> pure gain. */
        fun fit(measured: List<Double>, target: List<Double>): ChannelFit {
            if (measured.size == 1) {
                val m = measured[0]
                return ChannelFit(if (m > 1e-9) target[0] / m else 1.0, 0.0)
            }
            val n = measured.size
            val mx = measured.sum() / n
            val my = target.sum() / n
            var sxy = 0.0
            var sxx = 0.0
            for (i in 0 until n) {
                sxy += (measured[i] - mx) * (target[i] - my)
                sxx += (measured[i] - mx) * (measured[i] - mx)
            }
            val a = if (sxx > 1e-12) sxy / sxx else 1.0
            return ChannelFit(a, my - a * mx)
        }
    }
}

/** Three per-channel fits that turn camera values into white-balanced linear reflectance. */
data class RgbFit(val r: ChannelFit, val g: ChannelFit, val b: ChannelFit) {
    fun apply(rgb: Rgb) = Rgb(r.apply(rgb.r), g.apply(rgb.g), b.apply(rgb.b))
    fun toJson() = JSONArray().put(r.toJson()).put(g.toJson()).put(b.toJson())

    companion object {
        fun fromJson(arr: JSONArray) = RgbFit(
            ChannelFit.fromJson(arr.getJSONArray(0)),
            ChannelFit.fromJson(arr.getJSONArray(1)),
            ChannelFit.fromJson(arr.getJSONArray(2)),
        )

        /** points: measured neutral patches; targets: their known reflectance Y. */
        fun fit(points: List<Rgb>, targets: List<Double>) = RgbFit(
            ChannelFit.fit(points.map { it.r }, targets),
            ChannelFit.fit(points.map { it.g }, targets),
            ChannelFit.fit(points.map { it.b }, targets),
        )
    }
}

enum class CalKind(val label: String, val short: String) {
    GRAY1("그레이 1점", "1점"),
    TWO("그레이·화이트 2점", "2점"),
    THREE("블랙·그레이·화이트 3점", "3점"),
}

/** Known values of the user's neutral cards, as CIE L*. */
data class CardTargets(val whiteL: Double = 95.0, val grayL: Double = 50.0, val blackL: Double = 20.0) {
    val whiteY get() = ColorMath.lToY(whiteL)
    val grayY get() = ColorMath.lToY(grayL)
    val blackY get() = ColorMath.lToY(blackL)
}

/** One neutral patch check after calibration. */
data class PatchCheck(val name: String, val lab: Lab, val targetL: Double) {
    val deltaE: Double get() = ColorMath.deltaE2000(lab, Lab(targetL, 0.0, 0.0))
}

data class Calibration(
    val kind: CalKind,
    /** Fit in RAW camera space (null when the phone has no RAW). */
    val raw: RgbFit?,
    /** Fit in preview (processed) space. */
    val preview: RgbFit,
    val timeMillis: Long,
    val iso: Int,
    val exposureNs: Long,
    val checks: List<PatchCheck>,
) {
    val meanCheckDeltaE: Double get() = if (checks.isEmpty()) 0.0 else checks.sumOf { it.deltaE } / checks.size

    fun ageHours(now: Long = System.currentTimeMillis()) = (now - timeMillis) / 3_600_000.0

    /** Same exposure as when calibrated? Small rounding differences are tolerated. */
    fun matchesExposure(iso: Int, exposureNs: Long): Boolean {
        if (this.iso <= 0 || iso <= 0) return true
        val isoOk = abs(this.iso - iso) <= this.iso * 0.05
        val expOk = abs(this.exposureNs - exposureNs) <= this.exposureNs * 0.05
        return isoOk && expOk
    }

    fun toJson(): String = JSONObject().apply {
        put("kind", kind.name)
        if (raw != null) put("raw", raw.toJson())
        put("preview", preview.toJson())
        put("time", timeMillis)
        put("iso", iso)
        put("exp", exposureNs)
        put("checks", JSONArray().apply {
            checks.forEach {
                put(JSONObject().put("n", it.name).put("l", it.lab.l).put("a", it.lab.a).put("b", it.lab.b).put("t", it.targetL))
            }
        })
    }.toString()

    companion object {
        fun fromJson(s: String): Calibration? = try {
            val o = JSONObject(s)
            val checks = mutableListOf<PatchCheck>()
            val arr = o.optJSONArray("checks") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val c = arr.getJSONObject(i)
                checks += PatchCheck(c.getString("n"), Lab(c.getDouble("l"), c.getDouble("a"), c.getDouble("b")), c.getDouble("t"))
            }
            Calibration(
                kind = CalKind.valueOf(o.getString("kind")),
                raw = o.optJSONArray("raw")?.let { RgbFit.fromJson(it) },
                preview = RgbFit.fromJson(o.getJSONArray("preview")),
                timeMillis = o.getLong("time"),
                iso = o.optInt("iso"),
                exposureNs = o.optLong("exp"),
                checks = checks,
            )
        } catch (e: Exception) {
            null
        }
    }
}
