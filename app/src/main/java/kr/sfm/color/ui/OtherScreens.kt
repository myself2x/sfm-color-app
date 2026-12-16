package kr.sfm.color.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kr.sfm.color.AppModel
import kr.sfm.color.BuildConfigInfo
import kr.sfm.color.camera.CamSettings
import kr.sfm.color.camera.DeviceInfo

// ---------------- 기기 점검 ----------------

@Composable
fun DeviceCheckScreen(model: AppModel, firstRun: Boolean, onDone: () -> Unit, onBack: (() -> Unit)?) {
    val info = model.info
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopBar("기기 점검", onBack = onBack) { if (firstRun) Text("첫 실행", color = C.sub, fontSize = 12.sp) }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + android.os.Build.MODEL,
                color = C.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("후면 메인 카메라(ID ${info.cameraId}, ${info.hardwareLevelLabel})로 측정해요", color = C.sub, fontSize = 12.sp)
            SectionTitle("이 폰의 정확도 등급")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeviceInfo.Tier.values().forEach { t ->
                    val on = t == info.tier
                    Column(
                        Modifier.weight(1f)
                            .background(if (on) C.okBg else Color(0xFF1A1D23), RoundedCornerShape(10.dp))
                            .border(if (on) 2.dp else 1.dp, if (on) C.okDot else C.line2, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                    ) {
                        Text(t.label, color = if (on) C.ok else C.sub2, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(t.note, color = C.sub, fontSize = 11.sp)
                    }
                }
            }
            Card {
                SectionTitle("카메라")
                Check("수동 노출 · 초점", "앱에서 ISO·셔터·초점을 고정해요", info.manualSensor)
                Check("RAW 촬영 · 제조사 색 행렬", "가장 정확한 방식으로 측정해요", info.raw && info.forwardMatrix != null)
                Check("렌즈 셰이딩 정보", "화면 가장자리 밝기를 보정해요", info.lensShadingMap)
                Check("폰 보정 끄기", "노이즈 제거·샤픈을 끄고 표준 톤으로 받아요", info.noiseOff || info.sRgbToneCurve)
                Check("자동 렌즈 전환 끄기", "메인 카메라에 고정했어요", true)
            }
            Card {
                SectionTitle("화면 (눈으로 비교할 때만 영향)")
                Text("측정값은 화면 설정과 상관없어요. 다만 실물과 화면을 비교할 때를 위해 확인해 주세요.", color = C.sub, fontSize = 11.sp)
                Check("화면 모드: 자연", "설정 > 디스플레이 > 화면 모드", null)
                Check("눈 보호 모드 끄기", "화면이 노랗게 보이지 않게", null)
                Text("디스플레이 설정 열기 ›", color = C.link, fontSize = 13.sp, modifier = Modifier.clickable {
                    openDisplaySettings(ctx)
                }.padding(vertical = 4.dp))
            }
            if (info.tier != DeviceInfo.Tier.BEST) {
                Card { Text("이 폰은 RAW 측정을 지원하지 않아 미리보기 값으로 측정해요. 보정을 꼭 하고, 결과는 실물과 함께 확인해 주세요.", color = C.warn, fontSize = 13.sp) }
            }
            PrimaryButton(if (firstRun) "보정하러 가기" else "확인", Modifier.fillMaxWidth(), onClick = onDone)
        }
    }
}

@Composable
private fun Check(title: String, note: String, ok: Boolean?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
        val (mark, color) = when (ok) {
            true -> "✓" to C.okDot
            false -> "!" to Color(0xFFFFB547)
            null -> "○" to C.sub
        }
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { Text(mark, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, color = C.text, fontSize = 14.sp)
            Text(note + if (ok == false) " (이 폰은 지원 안 함)" else "", color = C.sub, fontSize = 11.sp)
        }
    }
}

private fun openDisplaySettings(ctx: Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

// ---------------- 기록 (1차: 정확도 확인용) ----------------

@Composable
fun LogScreen(model: AppModel) {
    val log by model.log.collectAsState()
    val ctx = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA) }
    Column(Modifier.fillMaxSize()) {
        TopBar("측정 기록") { Text("${log.size}건", color = C.sub, fontSize = 13.sp) }
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(if (confirmClear) "정말 지울까요?" else "모두 지우기", Modifier.weight(1f), enabled = log.isNotEmpty()) {
                if (confirmClear) { model.clearLog(); confirmClear = false } else confirmClear = true
            }
            PrimaryButton("CSV 공유", Modifier.weight(1f), enabled = log.isNotEmpty()) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "SFM 컬러 측정 기록")
                    putExtra(Intent.EXTRA_TEXT, model.store.logCsv(log))
                }
                ctx.startActivity(Intent.createChooser(send, "측정 기록 보내기"))
            }
        }
        Text("1차 버전은 측정 정확도를 확인하기 위한 기록이에요. 같은 원단을 여러 번 재서 값이 일정한지 비교해 보세요.",
            color = C.sub, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp))
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            items(log) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Swatch(hexColor(e.hex), 42)
                    Column(Modifier.weight(1f)) {
                        Text("${e.hex} · ${e.name}", color = C.text, fontSize = 14.sp)
                        Text("L* %.1f a* %.1f b* %.1f".format(e.lab.l, e.lab.a, e.lab.b), color = C.sub, fontFamily = Mono, fontSize = 11.sp)
                        Text("${fmt.format(Date(e.time))} · ${e.source} · ${e.calibration}" + if (e.raw) " · RAW" else "", color = C.sub, fontSize = 11.sp)
                        if (e.warnings.isNotBlank()) Text(e.warnings, color = C.warn, fontSize = 11.sp)
                    }
                    Text("삭제", color = C.bad, fontSize = 12.sp, modifier = Modifier.clickable { model.deleteLog(e) }.padding(6.dp))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
            }
        }
    }
}

// ---------------- 설정 ----------------

@Composable
fun SettingsScreen(model: AppModel, onDevice: () -> Unit, onCamera: () -> Unit, onHelp: (Help) -> Unit) {
    val settings by model.camSettings.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar("설정")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card {
                SectionTitle("카메라")
                MenuRow("카메라 설정", "ISO ${settings.iso} · ${CamSettings.shutterLabel(settings.exposureNs)}", onCamera)
                MenuRow("기기 점검", "정확도 등급 ${model.info.tier.label} (${model.info.tier.note})", onDevice)
            }
            Card {
                SectionTitle("측정이 정확하지 않을 때")
                Help.values().forEach { h -> MenuRow(h.title, "", { onHelp(h) }) }
            }
            Card {
                SectionTitle("앱 정보")
                Text("SFM 컬러 ${BuildConfigInfo.versionName(LocalContext.current)} · 1차 (측정 정확도)", color = C.sub2, fontSize = 13.sp)
                Text("다음 버전에서 SFM 추천·컬러표·학습·엑셀이 추가돼요.", color = C.sub, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun MenuRow(title: String, note: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = 14.sp)
            if (note.isNotEmpty()) Text(note, color = C.sub, fontSize = 11.sp)
        }
        Text("›", color = C.sub, fontSize = 18.sp)
    }
}

// ---------------- 도움말 ----------------

@Composable
fun HelpSheet(help: Help, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(onClick = onClose)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(C.bar, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .clickable(enabled = false) {}
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp).background(C.line2, CircleShape))
            Text(help.title, color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(help.cause, color = C.sub2, fontSize = 14.sp)
            SectionTitle("이렇게 해 보세요")
            help.steps.forEachIndexed { i, s ->
                Row {
                    Text("${i + 1}", color = C.link, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(end = 10.dp))
                    Text(s, color = C.text, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(4.dp))
            PrimaryButton("확인", Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}
