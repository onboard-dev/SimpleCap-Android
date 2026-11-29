package dev.simplecap.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.simplecap.android.Prefs

object C {
    val window = Color(0xFFF0F1F3)
    val panel = Color(0xFFFAFAFB)
    val line = Color(0xFFE1E4E8)
    val text = Color(0xFF202124)
    val sub = Color(0xFF5F6368)
    val accent = Color(0xFF0078D7)
    val accentBg = Color(0xFFD6E9FA)
}

fun Int.toC() = Color(this)

/** 市松模様つきの色見本。 */
@Composable
fun Swatch(color: Int, modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val a = android.graphics.Color.alpha(color)
    var m = modifier.clip(RoundedCornerShape(4.dp)).border(if (selected) 2.dp else 1.dp, if (selected) C.accent else Color(0xFF9AA0A6), RoundedCornerShape(4.dp))
    if (onClick != null) m = m.clickable { onClick() }
    Box(m.background(Color.White)) {
        if (a < 255) Box(Modifier.matchParentSize().background(Color(0xFFD0D0D0).copy(alpha = 0.6f)))
        Box(Modifier.matchParentSize().background(color.toC()))
        if (a == 0) Text("⊘", color = Color.Red, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
    }
}

/** 既定の 12 色(右クリックで変更できるPC版と同じ「色見本」)。 */
val DefaultPalette = intArrayOf(
    0xFFFF4545.toInt(), 0xFFFF8C00.toInt(), 0xFFFFD400.toInt(), 0xFF2EB82E.toInt(),
    0xFF00B7C3.toInt(), 0xFF0078D7.toInt(), 0xFF6B4FBB.toInt(), 0xFFE83E8C.toInt(),
    0xFF000000.toInt(), 0xFF666666.toInt(), 0xFFCCCCCC.toInt(), 0xFFFFFFFF.toInt()
)

/** 色の指定行: ラベル(タップで色見本)+ 最近よく使う 3 色。 */
@Composable
fun ColorRow(label: String, color: Int, key: String, prefs: Prefs, allowTransparent: Boolean, onPick: (Int) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var recents by remember { mutableStateOf(loadRecents(prefs, key)) }
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Swatch(color, Modifier.size(34.dp, 28.dp), onClick = { show = true })
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.sp, color = C.sub, modifier = Modifier.weight(1f).clickable { show = true })
        for (c in recents) {
            Swatch(c, Modifier.padding(start = 4.dp).size(26.dp), onClick = { onPick(c) })
        }
    }
    if (show) ColorDialog(color, allowTransparent, onDismiss = { show = false }) { c ->
        show = false
        onPick(c)
        if (android.graphics.Color.alpha(c) > 0) {
            recents = (listOf(c) + recents.filter { it != c }).take(3)
            saveRecents(prefs, key, recents)
        }
    }
}

private fun loadRecents(prefs: Prefs, key: String): List<Int> {
    val s = prefs.str("recent.$key", "")
    val l = s.split(',').mapNotNull { it.toLongOrNull()?.toInt() }
    return (l + DefaultPalette.toList()).distinct().take(3)
}

private fun saveRecents(prefs: Prefs, key: String, l: List<Int>) = prefs.putStr("recent.$key", l.joinToString(","))

@Composable
fun ColorDialog(initial: Int, allowTransparent: Boolean, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var r by remember { mutableStateOf(android.graphics.Color.red(initial).toFloat()) }
    var g by remember { mutableStateOf(android.graphics.Color.green(initial).toFloat()) }
    var b by remember { mutableStateOf(android.graphics.Color.blue(initial).toFloat()) }
    val cur = android.graphics.Color.rgb(r.toInt(), g.toInt(), b.toInt())
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(16.dp).width(300.dp)) {
            Text("🎨 色を選ぶ", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            for (row in DefaultPalette.toList().chunked(6)) {
                Row(Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in row) Swatch(c, Modifier.size(40.dp), onClick = { onPick(c) })
                }
            }
            if (allowTransparent) {
                TextButton(onClick = { onPick(android.graphics.Color.TRANSPARENT) }) { Text("⊘ 透明") }
            }
            Text("🎨 その他の色", fontSize = 12.sp, color = C.sub)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Swatch(cur, Modifier.size(44.dp))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Slider(r, { r = it }, valueRange = 0f..255f)
                    Slider(g, { g = it }, valueRange = 0f..255f)
                    Slider(b, { b = it }, valueRange = 0f..255f)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("キャンセル") }
                TextButton(onClick = { onPick(cur) }) { Text("決定") }
            }
        }
    }
}

/** ラベル + 値 + スライダー。 */
@Composable
fun NumRow(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, color = C.sub, modifier = Modifier.weight(1f))
            Text(value.toInt().toString(), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = C.text)
        }
        Slider(value.coerceIn(min, max), { onChange(it) }, valueRange = min..max)
    }
}

@Composable
fun TextEditDialog(title: String, initial: String, multiline: Boolean = true, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 16.sp) },
        text = { OutlinedTextField(t, { t = it }, singleLine = !multiline, minLines = if (multiline) 2 else 1, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onOk(t) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, okLabel: String = "OK", onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 16.sp) },
        text = { Text(message, fontSize = 14.sp) },
        confirmButton = { TextButton(onClick = onOk) { Text(okLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

@Composable
fun Divider(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(C.line))
