package kr.sfm.color.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kr.sfm.color.camera.CamSettings
import kr.sfm.color.color.Calibration
import kr.sfm.color.color.CardTargets
import kr.sfm.color.color.Lab
import org.json.JSONArray
import org.json.JSONObject

/** One saved test measurement (1차: 정확도 확인용 기록). */
data class LogEntry(
    val time: Long,
    val source: String,
    val hex: String,
    val lab: Lab,
    val name: String,
    val calibration: String,
    val raw: Boolean,
    val iso: Int,
    val exposureNs: Long,
    val warnings: String,
    val diag: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("t", time).put("src", source).put("hex", hex)
        .put("l", lab.l).put("a", lab.a).put("b", lab.b)
        .put("name", name).put("cal", calibration).put("raw", raw)
        .put("iso", iso).put("exp", exposureNs).put("warn", warnings).put("diag", diag)

    companion object {
        fun fromJson(o: JSONObject) = LogEntry(
            time = o.getLong("t"), source = o.getString("src"), hex = o.getString("hex"),
            lab = Lab(o.getDouble("l"), o.getDouble("a"), o.getDouble("b")),
            name = o.optString("name"), calibration = o.optString("cal"), raw = o.optBoolean("raw"),
            iso = o.optInt("iso"), exposureNs = o.optLong("exp"), warnings = o.optString("warn"),
            diag = o.optString("diag"),
        )
    }
}

class AppStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("sfm_color", Context.MODE_PRIVATE)
    private val logFile = File(context.filesDir, "measure_log.json")

    var firstRunDone: Boolean
        get() = prefs.getBoolean("first_run_done", false)
        set(v) { prefs.edit().putBoolean("first_run_done", v).apply() }

    var calibration: Calibration?
        get() = prefs.getString("calibration", null)?.let { Calibration.fromJson(it) }
        set(v) {
            prefs.edit().apply { if (v == null) remove("calibration") else putString("calibration", v.toJson()) }.apply()
        }

    var camSettings: CamSettings
        get() = CamSettings(
            manualExposure = prefs.getBoolean("cam_manual", true),
            iso = prefs.getInt("cam_iso", 100),
            exposureNs = prefs.getLong("cam_exp", 16_666_667L),
            awbMode = prefs.getInt("cam_awb", CamSettings().awbMode),
            manualFocus = prefs.getBoolean("cam_mf", false),
            focusDiopters = prefs.getFloat("cam_focus", 3f),
        )
        set(v) {
            prefs.edit()
                .putBoolean("cam_manual", v.manualExposure)
                .putInt("cam_iso", v.iso)
                .putLong("cam_exp", v.exposureNs)
                .putInt("cam_awb", v.awbMode)
                .putBoolean("cam_mf", v.manualFocus)
                .putFloat("cam_focus", v.focusDiopters)
                .apply()
        }

    var cardTargets: CardTargets
        get() = CardTargets(
            whiteL = prefs.getFloat("card_white", 95f).toDouble(),
            grayL = prefs.getFloat("card_gray", 50f).toDouble(),
            blackL = prefs.getFloat("card_black", 20f).toDouble(),
        )
        set(v) {
            prefs.edit()
                .putFloat("card_white", v.whiteL.toFloat())
                .putFloat("card_gray", v.grayL.toFloat())
                .putFloat("card_black", v.blackL.toFloat())
                .apply()
        }

    var roiSize: Double
        get() = prefs.getFloat("roi_size", 0.22f).toDouble()
        set(v) { prefs.edit().putFloat("roi_size", v.toFloat()).apply() }

    fun loadLog(): List<LogEntry> = try {
        if (!logFile.exists()) emptyList() else {
            val arr = JSONArray(logFile.readText())
            (0 until arr.length()).map { LogEntry.fromJson(arr.getJSONObject(it)) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveLog(entries: List<LogEntry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        logFile.writeText(arr.toString())
    }

    fun logCsv(entries: List<LogEntry>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA)
        val sb = StringBuilder("시간,방식,HEX,L,a,b,C,h,색이름,보정,RAW,ISO,셔터,경고,진단\n")
        entries.forEach { e ->
            sb.append(fmt.format(Date(e.time))).append(',')
                .append(e.source).append(',').append(e.hex).append(',')
                .append("%.2f,%.2f,%.2f,%.2f,%.1f".format(e.lab.l, e.lab.a, e.lab.b, e.lab.chroma, e.lab.hue)).append(',')
                .append(e.name).append(',').append(e.calibration).append(',')
                .append(if (e.raw) "Y" else "N").append(',')
                .append(e.iso).append(',').append(CamSettings.shutterLabel(e.exposureNs)).append(',')
                .append('"').append(e.warnings.replace("\"", "'")).append('"').append(',')
                .append(e.diag).append('\n')
        }
        return sb.toString()
    }
}
