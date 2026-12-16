package kr.sfm.color.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object C {
    val bg = Color(0xFF111317)
    val bar = Color(0xFF15181D)
    val card = Color(0xFF181B21)
    val cardHi = Color(0xFF1A2033)
    val line = Color(0xFF262A32)
    val line2 = Color(0xFF2E333D)
    val text = Color(0xFFECEEF2)
    val sub = Color(0xFFA3AAB6)
    val sub2 = Color(0xFFC4C9D2)
    val blue = Color(0xFF2F62E8)
    val blueLine = Color(0xFF4B7BFF)
    val link = Color(0xFF7FA4FF)
    val okBg = Color(0xFF16291F)
    val okLine = Color(0xFF23493A)
    val ok = Color(0xFF9BE3BF)
    val okDot = Color(0xFF3FCF8E)
    val warnBg = Color(0xFF2B2615)
    val warnLine = Color(0xFF5A4B1C)
    val warn = Color(0xFFFFD98A)
    val badBg = Color(0xFF2A1717)
    val badLine = Color(0xFF6B2C2C)
    val bad = Color(0xFFFFB4A8)
    val roi = Color(0xFF4BE39A)
}

val Mono = FontFamily.Monospace

@Composable
fun SfmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.blue, onPrimary = Color.White, background = C.bg, surface = C.card,
            onBackground = C.text, onSurface = C.text, secondary = C.link,
        ),
        content = content,
    )
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, right: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(C.bar).padding(horizontal = if (onBack != null) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "뒤로", tint = C.text) }
        }
        Text(title, color = C.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        right()
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
}

enum class Tone { OK, WARN, BAD, NEUTRAL, BLUE }

@Composable
fun Pill(text: String, tone: Tone = Tone.NEUTRAL, dot: Boolean = false, onClick: (() -> Unit)? = null) {
    val (bg, line, fg) = when (tone) {
        Tone.OK -> Triple(C.okBg, C.okLine, C.ok)
        Tone.WARN -> Triple(C.warnBg, C.warnLine, C.warn)
        Tone.BAD -> Triple(C.badBg, C.badLine, C.bad)
        Tone.BLUE -> Triple(C.blue, C.blue, Color.White)
        Tone.NEUTRAL -> Triple(Color(0xFF1F232A), C.line2, C.sub2)
    }
    var m = Modifier.background(bg, RoundedCornerShape(14.dp)).border(1.dp, line, RoundedCornerShape(14.dp))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(m.heightIn(min = 28.dp).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot) {
            Box(Modifier.size(7.dp).background(fg, CircleShape))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, highlight: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .background(if (highlight) C.cardHi else C.card, RoundedCornerShape(12.dp))
            .border(if (highlight) 2.dp else 1.dp, if (highlight) C.blueLine else C.line, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(text, color = C.sub2, fontSize = 13.sp, fontWeight = FontWeight.Bold)
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.blue, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFF1F232A), contentColor = C.text),
        border = androidx.compose.foundation.BorderStroke(1.dp, C.line2),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) { Text(text, fontSize = 15.sp) }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF1A1D23), RoundedCornerShape(10.dp))
            .border(1.dp, Color(0xFF2A2E36), RoundedCornerShape(10.dp)).padding(3.dp),
    ) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(36.dp)
                    .background(if (on) C.blue else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) { Text(o, color = if (on) Color.White else C.sub2, fontSize = 13.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal) }
        }
    }
}

@Composable
fun Swatch(color: Color, size: Int = 48) {
    Box(
        Modifier.size(size.dp).background(color, RoundedCornerShape(10.dp))
            .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(10.dp)),
    )
}

fun hexColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (e: Exception) {
    Color.Gray
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)
