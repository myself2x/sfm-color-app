package kr.sfm.color.ui

import android.hardware.camera2.CameraMetadata
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.sfm.color.AppModel
import kr.sfm.color.camera.CamSettings

private val ISO_STEPS = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600)
private val AWB_MODES = listOf(
    CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT to "주광 (5500K)",
    CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "흐린 날",
    CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT to "형광등",
    CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT to "백열등",
    CameraMetadata.CONTROL_AWB_MODE_AUTO to "자동",
)

@Composable
fun CameraSettingsScreen(model: AppModel, onBack: () -> Unit, onHelp: (Help) -> Unit) {
    val s by model.camSettings.collectAsState()
    val meta by model.camera.meta.collectAsState()
    val info = model.info
    val isoSteps = ISO_STEPS.filter { iso -> info.isoRange?.let { iso in it.lower..it.upper } ?: true }

    Column(Modifier.fillMaxSize()) {
        TopBar("카메라 설정", onBack = onBack) { Pill("메인 카메라 고정") }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CameraPreview(model.camera, Modifier.fillMaxWidth(0.6f).align(Alignment.CenterHorizontally))
            Text("지금: ISO ${meta.iso} · ${CamSettings.shutterLabel(meta.exposureNs)} · 초점 ${"%.1f".format(meta.focusDiopters)}D",
                color = C.sub, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))

            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("노출 직접 고정", color = C.text, fontSize = 14.sp)
                        Text(if (info.manualSensor) "ISO·셔터를 고정해 측정마다 밝기가 같아요" else "이 폰은 노출을 직접 고정할 수 없어요 (자동 노출 + 잠금)", color = C.sub, fontSize = 11.sp)
                    }
                    Switch(
                        checked = s.manualExposure && info.manualSensor, enabled = info.manualSensor,
                        onCheckedChange = { model.setSettings(s.copy(manualExposure = it)) },
                        colors = SwitchDefaults.colors(checkedTrackColor = C.blue),
                    )
                }
            }

            if (s.manualExposure && info.manualSensor) {
                Card {
                    Row { SectionTitle("ISO"); Text("  ${s.iso}", color = C.text, fontFamily = Mono, fontSize = 13.sp) }
                    val idx = isoSteps.indexOfFirst { it >= s.iso }.coerceAtLeast(0)
                    Slider(
                        value = idx.toFloat(), valueRange = 0f..(isoSteps.size - 1).toFloat(), steps = (isoSteps.size - 2).coerceAtLeast(0),
                        onValueChange = { model.setSettings(s.copy(iso = isoSteps[it.toInt().coerceIn(0, isoSteps.size - 1)])) },
                        colors = SliderDefaults.colors(thumbColor = C.blueLine, activeTrackColor = C.blueLine),
                    )
                    Text("낮을수록 잡음이 적어요. 바꾸면 보정을 다시 해야 해요.", color = C.sub, fontSize = 11.sp)
                }
                Card {
                    SectionTitle("셔터 (깜빡임 안전 값)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CamSettings.FLICKER_SAFE.forEach { (ns, label) ->
                            val on = kotlin.math.abs(ns - s.exposureNs) < ns * 0.03
                            Pill(label, if (on) Tone.BLUE else Tone.NEUTRAL, onClick = { model.setSettings(s.copy(exposureNs = ns)) })
                        }
                    }
                    Text("60Hz 조명에서 줄무늬가 생기지 않는 값만 골랐어요. 도움말 ›", color = C.link, fontSize = 12.sp,
                        modifier = Modifier.clickableNoRipple { onHelp(Help.FLICKER) })
                }
            }

            Card {
                SectionTitle("화이트밸런스 (미리보기용)")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    AWB_MODES.take(3).forEach { (mode, label) ->
                        Pill(label, if (s.awbMode == mode) Tone.BLUE else Tone.NEUTRAL, onClick = { model.setSettings(s.copy(awbMode = mode)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AWB_MODES.drop(3).forEach { (mode, label) ->
                        Pill(label, if (s.awbMode == mode) Tone.BLUE else Tone.NEUTRAL, onClick = { model.setSettings(s.copy(awbMode = mode)) })
                    }
                }
                Text("RAW 측정은 화이트밸런스와 상관없이 보정 카드로 색을 맞춰요. 화면에 보이는 색을 조명에 맞추는 용도예요.", color = C.sub, fontSize = 11.sp)
            }

            Card {
                SectionTitle("초점")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (meta.afLocked && !s.manualFocus) "초점 고정됨" else "자동 초점", if (meta.afLocked && !s.manualFocus) Tone.OK else Tone.NEUTRAL)
                    Pill("지금 초점 맞추고 고정", Tone.BLUE, onClick = { model.setSettings(s.copy(manualFocus = false)); model.camera.lockFocus() })
                    Pill("풀기", onClick = { model.camera.unlockFocus() })
                }
                if (info.minFocusDistance > 0f) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("수동 초점", color = C.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = s.manualFocus, onCheckedChange = { model.setSettings(s.copy(manualFocus = it)) },
                            colors = SwitchDefaults.colors(checkedTrackColor = C.blue))
                    }
                    if (s.manualFocus) {
                        Slider(
                            value = s.focusDiopters, valueRange = 0f..info.minFocusDistance,
                            onValueChange = { model.setSettings(s.copy(focusDiopters = it)) },
                            colors = SliderDefaults.colors(thumbColor = C.blueLine, activeTrackColor = C.blueLine),
                        )
                        val cm = if (s.focusDiopters > 0.01f) "약 %.0fcm".format(100f / s.focusDiopters) else "무한대"
                        Text("초점 거리 $cm", color = C.sub, fontSize = 11.sp)
                    }
                }
            }

            Card {
                SectionTitle("색 처리")
                Text("· RAW 측정: " + if (info.raw && info.forwardMatrix != null) "사용 (제조사 색 행렬)" else "지원 안 함", color = C.sub2, fontSize = 12.sp)
                Text("· 노이즈 제거 끄기: " + if (info.noiseOff) "적용" else "지원 안 함", color = C.sub2, fontSize = 12.sp)
                Text("· 샤픈 끄기: " + if (info.edgeOff) "적용" else "지원 안 함", color = C.sub2, fontSize = 12.sp)
                Text("· 표준 sRGB 톤: " + if (info.sRgbToneCurve) "적용" else "지원 안 함", color = C.sub2, fontSize = 12.sp)
                Text("· 비네팅(렌즈 셰이딩) 보정: " + if (info.lensShadingMap) "적용" else "지원 안 함", color = C.sub2, fontSize = 12.sp)
            }
            PrimaryButton("완료", Modifier.fillMaxWidth(), onClick = onBack)
        }
    }
}
