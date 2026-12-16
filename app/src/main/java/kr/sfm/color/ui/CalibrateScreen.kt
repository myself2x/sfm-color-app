package kr.sfm.color.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kr.sfm.color.AppModel
import kr.sfm.color.camera.Roi
import kr.sfm.color.color.CalKind
import kr.sfm.color.color.Calibration
import kr.sfm.color.color.CardTargets

private val THREE_AREAS = listOf(Roi(0.2, 0.5, 0.17), Roi(0.5, 0.5, 0.17), Roi(0.8, 0.5, 0.17))
private val TWO_AREAS = listOf(Roi(0.3, 0.5, 0.2), Roi(0.7, 0.5, 0.2))
private val CENTER_AREA = listOf(Roi(0.5, 0.5, 0.2))
private val THREE_NAMES = listOf("블랙", "그레이", "화이트")
private val TWO_NAMES = listOf("그레이", "화이트")

@Composable
fun CalibrateScreen(model: AppModel, onHelp: (Help) -> Unit) {
    val current by model.calibration.collectAsState()
    var method by remember { mutableIntStateOf(1) } // 0 gray, 1 gray+white, 2 three
    var oneShot by remember { mutableStateOf(true) }
    val samples = remember { mutableStateListOf<AppModel.PatchSample>() }
    var busy by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Calibration?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun reset() { samples.clear(); draft = null; error = null }

    val names = if (method == 2) THREE_NAMES else if (method == 1) TWO_NAMES else listOf("그레이")
    val needed = names.size
    val areas = when {
        method == 0 || !oneShot -> CENTER_AREA
        method == 1 -> TWO_AREAS
        else -> THREE_AREAS
    }
    val stepText = when {
        method == 0 -> "18% 그레이카드를 측정 박스에 꽉 차게 맞춰 주세요."
        oneShot && method == 1 -> "그레이·화이트 카드를 원단 놓을 자리에 나란히 두고, 두 박스에 한 장씩 들어오게 맞춰 주세요. 순서는 상관없어요."
        oneShot -> "블랙·그레이·화이트 카드를 원단 놓을 자리에 나란히 두고, 세 박스에 한 장씩 들어오게 맞춰 주세요. 순서는 상관없어요."
        samples.size < needed -> "${names[samples.size]} 카드를 측정 박스에 맞추고 [측정]을 눌러 주세요. (${samples.size + 1}/$needed)"
        else -> "모두 측정했어요."
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("보정 · 검증") {
            val c = current
            if (c == null) Pill("보정 없음", Tone.BAD, dot = true)
            else Pill(SimpleDateFormat("MM-dd HH:mm", Locale.KOREA).format(Date(c.timeMillis)) + " 보정", if (c.ageHours() > 12) Tone.WARN else Tone.OK, dot = true)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Segmented(listOf("그레이 1점", "그레이·화이트", "3점"), method) { method = it; reset() }
            if (method == 1) {
                Text("블랙 카드에 광택이 있으면 이 방식을 추천해요. 블랙 없이 그레이와 화이트로 맞춰요.", color = C.sub, fontSize = 11.sp)
            }
            if (method != 0) {
                Segmented(listOf(if (method == 1) "한 번에 (2장 나란히)" else "한 번에 (3장 나란히)", "하나씩"), if (oneShot) 0 else 1) { oneShot = it == 0; reset() }
            }
            CameraPreview(model.camera, Modifier.fillMaxWidth()) {
                RoiOverlay(areas, editable = false)
            }
            Text(stepText, color = C.sub2, fontSize = 13.sp)

            if (samples.isNotEmpty() && draft == null && !oneShot && method != 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    samples.forEachIndexed { i, _ -> Pill("${names[i]} ✓", Tone.OK) }
                }
            }

            error?.let { e ->
                Card { Text(e, color = C.bad, fontSize = 13.sp) }
            }

            val d = draft
            if (d != null) {
                CheckCard(d)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("다시 하기", Modifier.weight(1f)) { reset() }
                    PrimaryButton("보정 저장", Modifier.weight(1.4f)) {
                        model.saveCalibration(d); reset()
                        model.toast.value = "보정을 저장했어요"
                    }
                }
            } else {
                PrimaryButton(if (busy) "측정 중…" else "측정", Modifier.fillMaxWidth(), enabled = !busy) {
                    busy = true; error = null
                    scope.launch {
                        val got = model.samplePatches(areas)
                        if (method != 0 && !oneShot) samples += got.first() else { samples.clear(); samples += got }
                        if (samples.size >= needed) {
                            val (c, err) = model.buildCalibration(samples.toList())
                            draft = c; error = err
                            if (c == null) samples.clear()
                        }
                        busy = false
                    }
                }
            }

            Card {
                SectionTitle("이렇게 하면 정확해져요")
                listOf(
                    "카드는 원단을 놓을 바로 그 자리에, 같은 조명으로 찍어요.",
                    "조명은 비스듬히 비춰 반사를 피해요. 블랙 카드는 특히 반사가 잘 생겨요.",
                    "ISO·셔터를 바꾸거나 조명을 옮기면 다시 보정해요.",
                ).forEach { Text("· $it", color = C.sub2, fontSize = 12.sp) }
                Text("도움말 보기 ›", color = C.link, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp).clickableNoRipple { onHelp(Help.CALIBRATE) })
            }

            current?.let { c ->
                Card {
                    SectionTitle("지금 쓰는 보정")
                    Text("${c.kind.label} · ${if (c.raw != null) "RAW" else "미리보기"} · ISO ${c.iso} · ${kr.sfm.color.camera.CamSettings.shutterLabel(c.exposureNs)}", color = C.sub2, fontSize = 13.sp)
                    Text("무채색 검증 평균 ΔE %.1f".format(c.meanCheckDeltaE), color = C.sub2, fontSize = 13.sp)
                    Text("보정 지우기", color = C.bad, fontSize = 13.sp, modifier = Modifier.clickableNoRipple { model.clearCalibration() })
                }
            }
            CardTargetsEditor(model)
        }
    }
}

@Composable
private fun CheckCard(c: Calibration) {
    val good = c.checks.all { it.deltaE < 3.0 } && c.meanCheckDeltaE < 2.0
    Card(highlight = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("무채색 검증")
            Box(Modifier.weight(1f))
            Pill(if (good) "합격" else "확인 필요", if (good) Tone.OK else Tone.WARN, dot = true)
        }
        Text("평균 ΔE %.1f".format(c.meanCheckDeltaE), color = if (good) C.ok else C.warn, fontFamily = Mono, fontSize = 24.sp, fontWeight = FontWeight.Medium)
        c.checks.forEach { p ->
            Row {
                Text(p.name, color = C.text, fontSize = 13.sp, modifier = Modifier.width(56.dp))
                Text("L* %.1f (목표 %.0f) · a* %.1f · b* %.1f · ΔE %.1f".format(p.lab.l, p.targetL, p.lab.a, p.lab.b, p.deltaE), color = C.sub2, fontFamily = Mono, fontSize = 11.sp)
            }
        }
        if (c.kind != CalKind.GRAY1) {
            Text("무채색(밝기·회색) 정확도만 확인한 결과예요. 유채색 확인은 정답 값이 있는 컬러체커가 필요해요.", color = C.sub, fontSize = 11.sp)
        }
        if (!good) Text("a*·b*가 크면 조명이 섞였거나 반사가 있는 경우가 많아요. 조건을 확인하고 다시 해 보세요.", color = C.warn, fontSize = 12.sp)
    }
}

@Composable
private fun CardTargetsEditor(model: AppModel) {
    val t by model.cardTargets.collectAsState()
    var open by remember { mutableStateOf(false) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("카드 기준값 (L*)")
            Box(Modifier.weight(1f))
            Text(if (open) "닫기" else "바꾸기", color = C.link, fontSize = 13.sp, modifier = Modifier.clickableNoRipple { open = !open })
        }
        Text("화이트 %.0f · 그레이 %.0f · 블랙 %.0f".format(t.whiteL, t.grayL, t.blackL), color = C.sub2, fontSize = 13.sp)
        if (open) {
            Text("카드 설명서에 L* 값이 있으면 그 값을 넣어 주세요. 18% 그레이카드는 보통 50이에요.", color = C.sub, fontSize = 11.sp)
            var w by remember { mutableStateOf("%.1f".format(t.whiteL)) }
            var g by remember { mutableStateOf("%.1f".format(t.grayL)) }
            var k by remember { mutableStateOf("%.1f".format(t.blackL)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("화이트", w, Modifier.weight(1f)) { w = it }
                NumField("그레이", g, Modifier.weight(1f)) { g = it }
                NumField("블랙", k, Modifier.weight(1f)) { k = it }
            }
            PrimaryButton("저장", Modifier.fillMaxWidth()) {
                val nw = w.toDoubleOrNull(); val ng = g.toDoubleOrNull(); val nk = k.toDoubleOrNull()
                if (nw != null && ng != null && nk != null && nw > ng && ng > nk) {
                    model.setCardTargets(CardTargets(nw, ng, nk)); open = false
                    model.toast.value = "카드 기준값을 바꿨어요. 보정을 다시 해 주세요."
                } else model.toast.value = "화이트 > 그레이 > 블랙 순서로 숫자를 넣어 주세요"
            }
        }
    }
}

@Composable
private fun NumField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier,
    )
}
