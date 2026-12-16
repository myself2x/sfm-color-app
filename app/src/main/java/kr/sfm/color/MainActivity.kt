package kr.sfm.color

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kr.sfm.color.camera.DeviceInfo
import kr.sfm.color.ui.C
import kr.sfm.color.ui.CalibrateScreen
import kr.sfm.color.ui.CameraSettingsScreen
import kr.sfm.color.ui.Card
import kr.sfm.color.ui.DeviceCheckScreen
import kr.sfm.color.ui.Help
import kr.sfm.color.ui.HelpSheet
import kr.sfm.color.ui.LogScreen
import kr.sfm.color.ui.MeasureScreen
import kr.sfm.color.ui.PrimaryButton
import kr.sfm.color.ui.SettingsScreen
import kr.sfm.color.ui.SfmTheme

object BuildConfigInfo {
    fun versionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }
}

enum class Screen { DEVICE, MEASURE, CALIBRATE, LOG, SETTINGS, CAMERA }

class MainActivity : ComponentActivity() {
    private var model: AppModel? = null
    private val granted = mutableStateOf(false)

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted.value = ok
        if (ok) start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        granted.value = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted.value) start()
        setContent {
            SfmTheme {
                Box(Modifier.fillMaxSize().background(C.bg).statusBarsPadding().navigationBarsPadding()) {
                    val m = modelState.value
                    when {
                        !granted.value -> PermissionScreen { permission.launch(Manifest.permission.CAMERA) }
                        m == null -> Message(noCameraMessage.value ?: "카메라를 준비하는 중이에요…")
                        else -> App(m)
                    }
                }
            }
        }
    }

    private val modelState = mutableStateOf<AppModel?>(null)
    private val noCameraMessage = mutableStateOf<String?>(null)

    private fun start() {
        if (model != null) return
        val info = try { DeviceInfo.read(this) } catch (e: Exception) { null }
        if (info == null) {
            noCameraMessage.value = "후면 카메라를 찾지 못했어요."
            return
        }
        model = AppModel(applicationContext, info, lifecycleScope)
        modelState.value = model
    }

    override fun onResume() {
        super.onResume()
        model?.camera?.openIfNeeded()
    }

    override fun onPause() {
        super.onPause()
        model?.camera?.close()
    }

    override fun onDestroy() {
        super.onDestroy()
        model?.camera?.release()
    }
}

@Composable
private fun App(model: AppModel) {
    var screen by remember { mutableStateOf(if (model.store.firstRunDone) Screen.MEASURE else Screen.DEVICE) }
    var back by remember { mutableStateOf(Screen.MEASURE) }
    var help by remember { mutableStateOf<Help?>(null) }
    val toast by model.toast.collectAsState()
    val error by model.camera.error.collectAsState()
    val ctx = LocalContext.current

    LaunchedEffect(toast) {
        toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); model.toast.value = null }
    }
    LaunchedEffect(error) {
        error?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() }
    }
    BackHandler(enabled = help != null || screen == Screen.CAMERA || (screen == Screen.DEVICE && model.store.firstRunDone)) {
        when {
            help != null -> help = null
            else -> screen = back
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (screen) {
                Screen.DEVICE -> DeviceCheckScreen(
                    model, firstRun = !model.store.firstRunDone,
                    onDone = {
                        val first = !model.store.firstRunDone
                        model.store.firstRunDone = true
                        screen = if (first) Screen.CALIBRATE else back
                    },
                    onBack = if (model.store.firstRunDone) ({ screen = back }) else null,
                )
                Screen.MEASURE -> MeasureScreen(
                    model,
                    onCalibrate = { screen = Screen.CALIBRATE },
                    onCamera = { back = Screen.MEASURE; screen = Screen.CAMERA },
                    onHelp = { help = it },
                )
                Screen.CALIBRATE -> CalibrateScreen(model, onHelp = { help = it })
                Screen.LOG -> LogScreen(model)
                Screen.SETTINGS -> SettingsScreen(
                    model,
                    onDevice = { back = Screen.SETTINGS; screen = Screen.DEVICE },
                    onCamera = { back = Screen.SETTINGS; screen = Screen.CAMERA },
                    onHelp = { help = it },
                )
                Screen.CAMERA -> CameraSettingsScreen(model, onBack = { screen = back }, onHelp = { help = it })
            }
            help?.let { h -> HelpSheet(h) { help = null } }
        }
        if (screen != Screen.DEVICE && screen != Screen.CAMERA) {
            BottomNav(screen) { screen = it }
        }
    }
}

@Composable
private fun BottomNav(current: Screen, onSelect: (Screen) -> Unit) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
    Row(Modifier.fillMaxWidth().height(58.dp).background(C.bar)) {
        listOf(Screen.MEASURE to "측정", Screen.CALIBRATE to "보정", Screen.LOG to "기록", Screen.SETTINGS to "설정").forEach { (s, label) ->
            val on = s == current
            Box(
                Modifier.weight(1f).fillMaxSize().clickable { onSelect(s) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) C.link else C.sub, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun PermissionScreen(onAsk: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Card {
            Text("카메라 권한이 필요해요", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("원단 색을 측정하려면 카메라를 써야 해요. 사진은 폰 밖으로 보내지 않아요.", color = C.sub2, fontSize = 14.sp)
            PrimaryButton("권한 허용", Modifier.fillMaxWidth(), onClick = onAsk)
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = C.sub2) }
}
