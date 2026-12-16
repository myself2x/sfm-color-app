package kr.sfm.color.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.sfm.color.AppModel
import kr.sfm.color.MeasureResult
import kr.sfm.color.Phase
import kr.sfm.color.Warn
import kr.sfm.color.camera.CamSettings
import kr.sfm.color.camera.Roi
import kr.sfm.color.color.Lab

@Composable
fun MeasureHeader(model: AppModel, onCalibrate: () -> Unit, onCamera: () -> Unit) {
    val cal by model.calibration.collectAsState()
    val live by model.live.collectAsState()
    val settings by model.camSettings.collectAsState()
    val meta by model.camera.meta.collectAsState()
    TopBar("SFM 컬러") {
        val w = live?.warnings.orEmpty()
        when {
            cal == null -> Pill("보정 필요", Tone.BAD, dot = true, onClick = onCalibrate)
            Warn.CAL_CHANGED in w || Warn.CAL_OLD in w -> Pill("다시 보정", Tone.WARN, dot = true, onClick = onCalibrate)
            else -> Pill(cal!!.kind.short + " 보정 · ΔE %.1f".format(cal!!.meanCheckDeltaE), Tone.OK, dot = true, onClick = onCalibrate)
        }
        val manual = settings.manualExposure && model.info.manualSensor
        val iso = if (manual) settings.iso else meta.iso
        val shutter = CamSettings.shutterLabel(if (manual || meta.exposureNs <= 0) settings.exposureNs else meta.exposureNs)
        Pill("ISO $iso · $shutter" + if (model.info.raw) " · RAW" else "", onClick = onCamera)
    }
}

@Composable
fun MeasureScreen(model: AppModel, onCalibrate: () -> Unit, onCamera: () -> Unit, onHelp: (Help) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    DisposableEffect(tab) {
        model.measuring = tab == 0
        onDispose { model.measuring = false }
    }
    Column(Modifier.fillMaxSize()) {
        MeasureHeader(model, onCalibrate, onCamera)
        Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) {
            Segmented(listOf("실시간", "사진"), tab) { tab = it }
        }
        if (tab == 0) LiveTab(model, onHelp) else PhotoTab(model, onHelp)
    }
}

@Composable
private fun LiveTab(model: AppModel, onHelp: (Help) -> Unit) {
    val live by model.live.collectAsState()
    val roi by model.roi.collectAsState()
    val phase by model.phase.collectAsState()
    val result by model.result.collectAsState()
    val auto by model.autoMeasure.collectAsState()
    val phoneAuto by model.phoneAuto.collectAsState()
    DisposableEffect(Unit) { onDispose { model.setPhoneAuto(false) } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Segmented(listOf("정밀 측정 (보정)", "폰 자동"), if (phoneAuto) 1 else 0) { model.setPhoneAuto(it == 1) }
        if (phoneAuto) {
            Text("폰 카메라 앱처럼 노출·화이트밸런스·색 처리를 폰이 자동으로 해요. 보정은 쓰지 않고, 기록에 '폰 자동'으로 따로 표시돼요.",
                color = C.sub, fontSize = 11.sp)
        }
        // A bit narrower than the screen so the readout and buttons fit without scrolling.
        CameraPreview(model.camera, Modifier.fillMaxWidth(0.8f).align(Alignment.CenterHorizontally)) {
            RoiOverlay(listOf(roi), editable = true, onChange = { model.setRoi(it) })
            Row(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                when (phase) {
                    Phase.CAPTURING -> Pill(if (phoneAuto) "측정 중…" else "RAW 측정 중…", Tone.BLUE)
                    Phase.RESULT -> Pill(if (result?.raw == true) "RAW 측정값" else if (phoneAuto) "폰 자동 측정값" else "측정값", Tone.OK, dot = true)
                    Phase.LIVE -> if ((live?.stability ?: 0f) >= 1f) Pill("안정됨", Tone.OK, dot = true) else Pill("미리보기")
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                live?.warnings?.filter { it != Warn.NO_CAL }?.take(2)?.forEach { w ->
                    Pill(w.text + " ›", if (w.blocking) Tone.BAD else Tone.WARN, onClick = { onHelp(w.help) })
                }
                if (phase == Phase.LIVE) {
                    LinearProgressIndicator(
                        progress = { live?.stability ?: 0f },
                        modifier = Modifier.width(140.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = C.okDot, trackColor = Color(0x33FFFFFF),
                    )
                }
            }
        }
        Text("탭: 박스 이동 · 두 번 탭: 가운데 · 두 손가락: 크기", color = C.sub, fontSize = 11.sp)

        val r = result
        if (r != null && phase == Phase.RESULT) {
            ReadoutCard(r.lab, r.hex, r.name, if (r.raw) "RAW · ${r.frames}장 평균" else if (phoneAuto) "폰 자동 · ${r.frames}프레임 평균" else "미리보기 ${r.frames}프레임 평균", r.warnings, onHelp)
        } else live?.let {
            ReadoutCard(it.lab, it.hex, kr.sfm.color.color.KsColorName.of(it.lab), "미리보기 (확정 전)", emptyList(), onHelp, dim = true)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(if (auto) "자동 측정 ON" else "자동 측정 OFF", Modifier.weight(1f)) {
                model.autoMeasure.value = !auto
            }
            if (phase == Phase.RESULT) {
                SecondaryButton("다시 측정", Modifier.weight(1f)) { model.resetToLive() }
            } else {
                SecondaryButton("지금 측정", Modifier.weight(1f), enabled = phase == Phase.LIVE) { model.measureNow() }
            }
        }
        PrimaryButton("기록에 저장", Modifier.fillMaxWidth(), enabled = r != null && phase == Phase.RESULT) {
            r?.let { model.saveResult("실시간", it); model.resetToLive() }
        }
        if (!phoneAuto && model.calibration.collectAsState().value == null) {
            Card { Text("보정하지 않은 값이에요. 정확한 측정을 위해 먼저 [보정]에서 블랙·그레이·화이트 카드로 보정해 주세요.", color = C.warn, fontSize = 13.sp) }
        }
    }
}

@Composable
fun ReadoutCard(
    lab: Lab, hex: String, name: String, source: String, warnings: List<Warn>,
    onHelp: (Help) -> Unit, dim: Boolean = false,
) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Swatch(hexColor(hex), 56)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(hex, color = if (dim) C.sub2 else C.text, fontFamily = Mono, fontSize = 17.sp)
                    Text(name, color = C.sub2, fontSize = 14.sp)
                }
                Text("L* %.1f · C* %.1f · h %.0f°".format(lab.l, lab.chroma, lab.hue), color = C.sub, fontFamily = Mono, fontSize = 12.sp)
                Text("a* %.1f · b* %.1f · $source".format(lab.a, lab.b), color = C.sub, fontSize = 11.sp)
            }
        }
        if (kr.sfm.color.color.ColorMath.outOfSrgb(lab)) {
            Text("화면으로 다 표현할 수 없는 진한 색이에요. 스와치는 근사치예요.", color = C.sub, fontSize = 11.sp)
        }
        warnings.forEach { w ->
            Pill(w.text + " ›", if (w.blocking) Tone.BAD else Tone.WARN, onClick = { onHelp(w.help) })
        }
    }
}

@Composable
private fun PhotoTab(model: AppModel, onHelp: (Help) -> Unit) {
    val photo by model.photo.collectAsState()
    val busy by model.photoBusy.collectAsState()
    val roi by model.roi.collectAsState()
    if (!model.info.raw) {
        Column(Modifier.padding(14.dp)) {
            Card { Text("이 폰은 RAW 촬영을 지원하지 않아 사진 측정은 다음 버전에서 지원할 예정이에요. 실시간 측정을 이용해 주세요.", color = C.sub2) }
        }
        return
    }
    val p = photo
    if (p == null) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CameraPreview(model.camera, Modifier.fillMaxWidth()) {
                RoiOverlay(listOf(roi), editable = false)
            }
            Text("보정·카메라 설정이 그대로 적용된 RAW 사진을 찍어요. 찍은 뒤 확대해서 여러 곳을 잴 수 있어요.", color = C.sub, fontSize = 12.sp)
            PrimaryButton(if (busy) "찍는 중…" else "촬영", Modifier.fillMaxWidth(), enabled = !busy) { model.capturePhoto() }
        }
        return
    }
    PhotoViewer(model, p.second, onHelp)
}

@Composable
private fun PhotoViewer(model: AppModel, bitmap: android.graphics.Bitmap, onHelp: (Help) -> Unit) {
    val regions by model.photoRegions.collectAsState()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var areaSize by remember { mutableFloatStateOf(0.08f) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val ratio = bitmap.width.toFloat() / bitmap.height

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(14.dp)).background(Color.Black)
                .onSizeChanged { box = it }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        val maxX = box.width * (scale - 1) / 2
                        val maxY = box.height * (scale - 1) / 2
                        offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        // Undo the zoom: content point = centre + (screen - centre - offset) / scale
                        val cx = box.width / 2f; val cy = box.height / 2f
                        val x = cx + (pos.x - cx - offset.x) / scale
                        val y = cy + (pos.y - cy - offset.y) / scale
                        model.addPhotoRegion(Roi((x / box.width).toDouble(), (y / box.height).toDouble(), areaSize.toDouble() / scale))
                    }
                },
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                },
            ) {
                Image(image, contentDescription = "찍은 사진", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    regions.forEach { drawBrackets(it.roi, Color(0xFFFFD166)) }
                }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(10.dp)) { Pill("%.1f×".format(scale)) }
        }
        Text("두 손가락으로 확대·이동, 탭하면 그 자리를 측정해요.", color = C.sub, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("측정 크기", color = C.sub2, fontSize = 13.sp, modifier = Modifier.width(70.dp))
            Slider(
                value = areaSize, onValueChange = { areaSize = it }, valueRange = 0.02f..0.25f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = C.blueLine, activeTrackColor = C.blueLine),
            )
        }
        regions.forEach { reg ->
            RegionRow(reg.id, reg.result, onHelp,
                onSave = { model.saveResult("앱 촬영", reg.result) },
                onDelete = { model.removePhotoRegion(reg.id) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("닫기", Modifier.weight(1f)) { model.closePhoto() }
            PrimaryButton("새로 찍기", Modifier.weight(1f)) { model.closePhoto(); model.capturePhoto() }
        }
    }
}

@Composable
private fun RegionRow(id: Int, r: MeasureResult, onHelp: (Help) -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(24.dp).background(Color(0xFFFFD166), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                Text("$id", color = Color(0xFF2A1F00), fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Swatch(hexColor(r.hex), 40)
            Column(Modifier.weight(1f)) {
                Text("${r.hex} · ${r.name}", color = C.text, fontSize = 14.sp)
                Text("L* %.1f · C* %.1f · h %.0f°".format(r.lab.l, r.lab.chroma, r.lab.hue), color = C.sub, fontFamily = Mono, fontSize = 11.sp)
            }
            Text("저장", color = C.link, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onSave).padding(6.dp))
            Text("삭제", color = C.bad, fontSize = 13.sp, modifier = Modifier.clickable(onClick = onDelete).padding(6.dp))
        }
        r.warnings.forEach { w -> Pill(w.text + " ›", Tone.WARN, onClick = { onHelp(w.help) }) }
    }
}

