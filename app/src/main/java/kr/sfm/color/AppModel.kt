package kr.sfm.color

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.sfm.color.camera.AreaStats
import kr.sfm.color.camera.CamSettings
import kr.sfm.color.camera.CameraController
import kr.sfm.color.camera.ColorPipeline
import kr.sfm.color.camera.DeviceInfo
import kr.sfm.color.camera.RawFrame
import kr.sfm.color.camera.Roi
import kr.sfm.color.camera.YuvFrame
import kr.sfm.color.color.CalKind
import kr.sfm.color.color.Calibration
import kr.sfm.color.color.CardTargets
import kr.sfm.color.color.ColorMath
import kr.sfm.color.color.KsColorName
import kr.sfm.color.color.Lab
import kr.sfm.color.color.PatchCheck
import kr.sfm.color.color.Rgb
import kr.sfm.color.color.RgbFit
import kr.sfm.color.data.AppStore
import kr.sfm.color.data.LogEntry
import kr.sfm.color.ui.Help

/** Problems the app can detect while measuring. Each links to a help page. */
enum class Warn(val text: String, val help: Help, val blocking: Boolean) {
    CLIP("너무 밝아요 (하얗게 날아감)", Help.CLIP, true),
    DARK("너무 어두워요", Help.DARK, false),
    BANDING("조명 깜빡임(줄무늬) 감지", Help.FLICKER, false),
    GLARE("광택·반사가 있어요", Help.GLARE, false),
    UNEVEN("색이 고르지 않아요", Help.UNEVEN, false),
    NO_CAL("보정하지 않았어요", Help.CALIBRATE, false),
    CAL_CHANGED("보정 후 카메라 설정이 바뀌었어요", Help.CALIBRATE, false),
    CAL_OLD("보정한 지 오래됐어요", Help.CALIBRATE, false),
    SHUTTER("셔터가 깜빡임에 안전하지 않아요", Help.FLICKER, false),
}

data class LiveReading(
    val lab: Lab,
    val hex: String,
    val stats: AreaStats,
    val warnings: List<Warn>,
    /** 0..1 progress toward "stable". */
    val stability: Float,
)

data class MeasureResult(
    val lab: Lab,
    val hex: String,
    val name: String,
    val raw: Boolean,
    val frames: Int,
    val warnings: List<Warn>,
    val iso: Int,
    val exposureNs: Long,
    val time: Long = System.currentTimeMillis(),
    /** Raw numbers behind the warnings, kept in the log for tuning. */
    val diag: String = "",
)

enum class Phase { LIVE, CAPTURING, RESULT }

data class PhotoRegion(val id: Int, val roi: Roi, val result: MeasureResult)

class AppModel(context: Context, val info: DeviceInfo, private val scope: CoroutineScope) {
    val store = AppStore(context)
    val camera = CameraController(context, info)

    val calibration = MutableStateFlow(store.calibration)
    val cardTargets = MutableStateFlow(store.cardTargets)
    val camSettings = MutableStateFlow(store.camSettings)
    val roi = MutableStateFlow(Roi.CENTER.copy(size = store.roiSize))
    val autoMeasure = MutableStateFlow(true)
    /** 폰 자동 mode: the phone's own processing, no calibration. Kept apart from calibrated records. */
    val phoneAuto = MutableStateFlow(false)

    private val _live = MutableStateFlow<LiveReading?>(null)
    val live: StateFlow<LiveReading?> = _live
    private val _phase = MutableStateFlow(Phase.LIVE)
    val phase: StateFlow<Phase> = _phase
    private val _result = MutableStateFlow<MeasureResult?>(null)
    val result: StateFlow<MeasureResult?> = _result
    val log = MutableStateFlow(store.loadLog())
    val toast = MutableStateFlow<String?>(null)

    /** When false (other screens), live analysis keeps running but does not auto-capture. */
    var measuring = false

    private var pipeline = ColorPipeline(info, calibration.value)
    private val history = ArrayDeque<Pair<Long, Lab>>()
    private var labAtResult: Lab? = null
    private var captureJob: Job? = null
    private var prevProfile: DoubleArray? = null
    private var flickerScore = 0.0

    init {
        camera.updateSettings(camSettings.value)
        scope.launch {
            camera.yuv.collect { f -> if (f != null) onFrame(f) }
        }
    }

    fun refreshPipeline() {
        pipeline = ColorPipeline(info, calibration.value)
    }

    fun setSettings(s: CamSettings) {
        camSettings.value = s
        store.camSettings = s
        camera.updateSettings(s.copy(phoneAuto = phoneAuto.value))
    }

    fun setPhoneAuto(on: Boolean) {
        if (phoneAuto.value == on) return
        phoneAuto.value = on
        camera.updateSettings(camSettings.value.copy(phoneAuto = on))
        resetToLive()
    }

    private fun toLab(rgb: Rgb): Lab =
        if (phoneAuto.value) ColorMath.xyzToLab(ColorMath.linearSrgbToXyzD50(rgb)) else pipeline.previewToLab(rgb)

    fun setRoi(r: Roi) {
        roi.value = r.copy(
            u = r.u.coerceIn(0.08, 0.92),
            v = r.v.coerceIn(0.08, 0.92),
            size = r.size.coerceIn(0.06, 0.6),
        )
        store.roiSize = roi.value.size
        resetToLive()
    }

    fun resetToLive() {
        _phase.value = Phase.LIVE
        _result.value = null
        labAtResult = null
        history.clear()
    }

    private fun calWarnings(): List<Warn> {
        if (phoneAuto.value) return emptyList()
        val cal = calibration.value ?: return listOf(Warn.NO_CAL)
        val out = mutableListOf<Warn>()
        val m = camera.meta.value
        if (!cal.matchesExposure(m.iso, m.exposureNs)) out += Warn.CAL_CHANGED
        if (cal.ageHours() > 12) out += Warn.CAL_OLD
        return out
    }

    /**
     * Flicker bands move or pulse from frame to frame while object edges stay put, so compare the
     * row-brightness profile with the previous frame. Only counts while the scene itself is still.
     */
    private fun updateFlicker(frame: YuvFrame, sceneStill: Boolean): Boolean {
        val prof = frame.rowProfile()
        val prev = prevProfile
        prevProfile = prof
        if (prev == null || prev.size != prof.size || prof.isEmpty() || !sceneStill) {
            flickerScore *= 0.8
            return flickerScore > 0.012
        }
        var mean = 0.0
        for (i in prof.indices) mean += prof[i] - prev[i]
        mean /= prof.size
        var sq = 0.0
        for (i in prof.indices) { val d = prof[i] - prev[i] - mean; sq += d * d }
        val rms = kotlin.math.sqrt(sq / prof.size)
        flickerScore = flickerScore * 0.7 + rms * 0.3
        return flickerScore > 0.012
    }

    private fun statWarnings(st: AreaStats, banding: Double): List<Warn> {
        val out = mutableListOf<Warn>()
        if (st.clipFraction > 0.01) out += Warn.CLIP
        if (st.meanLevel < 0.012) out += Warn.DARK
        if (banding > 0.0) out += Warn.BANDING
        if (st.glareFraction > 0.03) out += Warn.GLARE
        if (st.chromaSpread > 0.035) out += Warn.UNEVEN
        val s = camSettings.value
        if (!phoneAuto.value && s.manualExposure && info.manualSensor && !CamSettings.isFlickerSafe(s.exposureNs)) out += Warn.SHUTTER
        return out
    }

    private fun onFrame(frame: YuvFrame) {
        val st = frame.area(roi.value, info.sensorOrientation)
        val lab = toLab(st.rgb)
        val last = history.lastOrNull()?.second
        val sceneStill = last != null && ColorMath.deltaE76(last, lab) < 1.5
        // A flicker warning needs both stripes in this frame and stripes that change between frames.
        val banding = if (updateFlicker(frame, sceneStill) && frame.banding() > 0.012) 1.0 else 0.0
        val warnings = statWarnings(st, banding) + calWarnings()
        val now = SystemClock.elapsedRealtime()
        history.addLast(now to lab)
        while (history.isNotEmpty() && now - history.first().first > 900) history.removeFirst()

        // Stability: every reading in the last ~0.8 s within 1.2 ΔE of their mean.
        val span = if (history.size > 1) now - history.first().first else 0L
        val ml = history.map { it.second }
        val mean = Lab(ml.sumOf { it.l } / ml.size, ml.sumOf { it.a } / ml.size, ml.sumOf { it.b } / ml.size)
        val spread = ml.maxOf { ColorMath.deltaE76(it, mean) }
        val stable = span >= 750 && spread < 1.2 && warnings.none { it.blocking }
        val progress = if (spread >= 1.2 || warnings.any { it.blocking }) 0f else (span / 750f).coerceIn(0f, 1f)

        _live.value = LiveReading(lab, hexOf(lab), st, warnings, progress)

        when (_phase.value) {
            Phase.LIVE -> if (measuring && autoMeasure.value && stable) measureNow()
            Phase.RESULT -> {
                val base = labAtResult
                if (base != null && ColorMath.deltaE76(base, lab) > 5.0) resetToLive()
            }
            Phase.CAPTURING -> {}
        }
    }

    private fun hexOf(lab: Lab) = ColorMath.hex(ColorMath.labToSrgb8(lab))

    /** Capture RAW frames (or average the preview when RAW is unavailable) and show the result. */
    fun measureNow() {
        if (_phase.value == Phase.CAPTURING) return
        val liveNow = _live.value ?: return
        _phase.value = Phase.CAPTURING
        labAtResult = liveNow.lab
        captureJob = scope.launch {
            val r = measureArea(roi.value, liveNow)
            _result.value = r
            _phase.value = Phase.RESULT
        }
    }

    private suspend fun measureArea(area: Roi, liveNow: LiveReading): MeasureResult {
        val frames = if (phoneAuto.value) emptyList() else camera.captureRaw(3)
        val meta = camera.meta.value
        if (frames.isEmpty()) {
            val labs = history.map { it.second }
            val lab = Lab(labs.sumOf { it.l } / labs.size, labs.sumOf { it.a } / labs.size, labs.sumOf { it.b } / labs.size)
            return MeasureResult(lab, hexOf(lab), KsColorName.of(lab), false, labs.size, liveNow.warnings, meta.iso, meta.exposureNs)
        }
        return withContext(Dispatchers.Default) {
            val stats = frames.map { it.area(area, info.sensorOrientation) }
            val cam = Rgb(stats.sumOf { it.rgb.r } / stats.size, stats.sumOf { it.rgb.g } / stats.size, stats.sumOf { it.rgb.b } / stats.size)
            val lab = pipeline.rawToLab(cam, frames.first().asShotNeutral)
            val w = (liveNow.warnings.filter { it != Warn.CLIP } +
                (if (stats.any { it.clipFraction > 0.005 }) listOf(Warn.CLIP) else emptyList())).distinct()
            val st0 = stats.first()
            MeasureResult(
                lab, hexOf(lab), KsColorName.of(lab), true, frames.size, w, frames.first().iso, frames.first().exposureNs,
                diag = "glare=%.3f chroma=%.4f lumCV=%.3f clip=%.4f flicker=%.4f".format(
                    st0.glareFraction, st0.chromaSpread, st0.unevenness, st0.clipFraction, flickerScore,
                ),
            )
        }
    }

    fun saveResult(source: String, r: MeasureResult) {
        val cal = calibration.value
        val auto = phoneAuto.value && !r.raw
        val entry = LogEntry(
            time = r.time, source = if (auto) "$source · 폰 자동" else source, hex = r.hex, lab = r.lab, name = r.name,
            calibration = if (auto) "폰 자동 (보정 없음)" else cal?.kind?.label ?: "보정 없음",
            raw = r.raw, iso = r.iso, exposureNs = r.exposureNs,
            warnings = r.warnings.joinToString(" / ") { it.text },
            diag = r.diag,
        )
        val list = listOf(entry) + log.value
        log.value = list
        store.saveLog(list)
        toast.value = "기록에 저장했어요"
    }

    fun deleteLog(entry: LogEntry) {
        val list = log.value.filter { it !== entry }
        log.value = list
        store.saveLog(list)
    }

    fun clearLog() {
        log.value = emptyList()
        store.saveLog(emptyList())
    }

    // ---------------- Calibration ----------------

    data class PatchSample(val preview: Rgb, val raw: Rgb?, val clip: Double, val level: Double)

    /** Average a few preview frames and a RAW burst for each area. */
    suspend fun samplePatches(areas: List<Roi>): List<PatchSample> {
        val previews = areas.map { mutableListOf<Rgb>() }
        var clip = DoubleArray(areas.size)
        repeat(8) {
            val f = camera.yuv.value
            if (f != null) areas.forEachIndexed { i, a ->
                val st = f.area(a, info.sensorOrientation)
                previews[i] += st.rgb
                clip[i] = maxOf(clip[i], st.clipFraction)
            }
            delay(70)
        }
        val frames = camera.captureRaw(3)
        return withContext(Dispatchers.Default) {
            areas.mapIndexed { i, a ->
                val p = previews[i]
                val pv = if (p.isEmpty()) Rgb(0.0, 0.0, 0.0) else Rgb(p.sumOf { it.r } / p.size, p.sumOf { it.g } / p.size, p.sumOf { it.b } / p.size)
                var rawRgb: Rgb? = null
                if (frames.isNotEmpty()) {
                    val st = frames.map { it.area(a, info.sensorOrientation) }
                    rawRgb = Rgb(st.sumOf { it.rgb.r } / st.size, st.sumOf { it.rgb.g } / st.size, st.sumOf { it.rgb.b } / st.size)
                    clip[i] = maxOf(clip[i], st.maxOf { it.clipFraction })
                }
                PatchSample(pv, rawRgb, clip[i], 0.2126 * pv.r + 0.7152 * pv.g + 0.0722 * pv.b)
            }
        }
    }

    /**
     * Build a calibration from neutral patches. With three patches the order on the table doesn't matter:
     * they are sorted dark -> light and matched to black, gray, white.
     */
    fun buildCalibration(samples: List<PatchSample>): Pair<Calibration?, String?> {
        val t = cardTargets.value
        val kind = when {
            samples.size >= 3 -> CalKind.THREE
            samples.size == 2 -> CalKind.TWO
            else -> CalKind.GRAY1
        }
        val sorted = samples.sortedBy { it.level }
        if (sorted.any { it.clip > 0.01 }) return null to "카드가 하얗게 날아갔어요. 노출을 낮추거나 조명을 멀리 두고 다시 해 주세요."
        if (sorted.any { it.level < 0.003 }) return null to "카드가 너무 어둡게 찍혔어요. 노출을 올려 주세요."
        val targets: List<Double>
        val names: List<String>
        val targetLs: List<Double>
        if (kind == CalKind.THREE) {
            val (k, g, w) = Triple(sorted[0].level, sorted[1].level, sorted[2].level)
            if (g < k * 1.8 || w < g * 1.8) {
                return null to "블랙·그레이·화이트 카드를 구분하지 못했어요. 세 장이 각각 측정 박스 안에 들어오게 놓아 주세요."
            }
            targets = listOf(t.blackY, t.grayY, t.whiteY)
            names = listOf("블랙", "그레이", "화이트")
            targetLs = listOf(t.blackL, t.grayL, t.whiteL)
        } else if (kind == CalKind.TWO) {
            if (sorted[1].level < sorted[0].level * 1.8) {
                return null to "그레이와 화이트 카드를 구분하지 못했어요. 두 장이 각각 측정 박스 안에 들어오게 놓아 주세요."
            }
            targets = listOf(t.grayY, t.whiteY)
            names = listOf("그레이", "화이트")
            targetLs = listOf(t.grayL, t.whiteL)
        } else {
            targets = listOf(t.grayY)
            names = listOf("그레이")
            targetLs = listOf(t.grayL)
        }
        val previewFit = RgbFit.fit(sorted.map { it.preview }, targets)
        val rawFit = if (sorted.all { it.raw != null }) RgbFit.fit(sorted.map { it.raw!! }, targets) else null
        val m = camera.meta.value
        val draft = Calibration(kind, rawFit, previewFit, System.currentTimeMillis(), m.iso, m.exposureNs, emptyList())
        val p = ColorPipeline(info, draft)
        val checks = sorted.mapIndexed { i, s ->
            val lab = if (s.raw != null && rawFit != null) p.rawToLab(s.raw, null) else p.previewToLab(s.preview)
            PatchCheck(names[i], lab, targetLs[i])
        }
        return draft.copy(checks = checks) to null
    }

    fun saveCalibration(c: Calibration) {
        calibration.value = c
        store.calibration = c
        refreshPipeline()
        resetToLive()
    }

    fun clearCalibration() {
        calibration.value = null
        store.calibration = null
        refreshPipeline()
    }

    fun setCardTargets(t: CardTargets) {
        cardTargets.value = t
        store.cardTargets = t
    }

    // ---------------- Photo mode ----------------

    val photo = MutableStateFlow<Pair<RawFrame, Bitmap>?>(null)
    val photoRegions = MutableStateFlow<List<PhotoRegion>>(emptyList())
    val photoBusy = MutableStateFlow(false)

    fun capturePhoto() {
        if (photoBusy.value) return
        photoBusy.value = true
        scope.launch {
            val frames = camera.captureRaw(1)
            val f = frames.firstOrNull()
            if (f == null) {
                toast.value = "사진을 찍지 못했어요. 다시 시도해 주세요."
            } else {
                val bmp = withContext(Dispatchers.Default) {
                    f.render(1080, info.sensorOrientation, pipeline.rawPixelToArgb(f.asShotNeutral))
                }
                photo.value = f to bmp
                photoRegions.value = emptyList()
            }
            photoBusy.value = false
        }
    }

    fun closePhoto() {
        photo.value = null
        photoRegions.value = emptyList()
    }

    fun addPhotoRegion(area: Roi) {
        val (frame, _) = photo.value ?: return
        scope.launch {
            val r = withContext(Dispatchers.Default) {
                val st = frame.area(area, info.sensorOrientation)
                val lab = pipeline.rawToLab(st.rgb, frame.asShotNeutral)
                val w = mutableListOf<Warn>()
                if (st.clipFraction > 0.005) w += Warn.CLIP
                if (st.glareFraction > 0.03) w += Warn.GLARE
                if (st.chromaSpread > 0.035) w += Warn.UNEVEN
                w += calWarnings().filter { it != Warn.CAL_CHANGED }
                MeasureResult(lab, hexOf(lab), KsColorName.of(lab), true, 1, w, frame.iso, frame.exposureNs)
            }
            val id = (photoRegions.value.maxOfOrNull { it.id } ?: 0) + 1
            photoRegions.value = photoRegions.value + PhotoRegion(id, area, r)
        }
    }

    fun removePhotoRegion(id: Int) {
        photoRegions.value = photoRegions.value.filter { it.id != id }
    }
}
