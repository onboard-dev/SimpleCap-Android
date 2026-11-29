package dev.simplecap.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import dev.simplecap.android.Prefs
import dev.simplecap.android.Library

/**
 * 設定。PC 版の「キャプチャ保存フォルダ」「Resilio Sync フォルダ」は Android 版では持たない
 * (保存先はアプリ専用フォルダ固定)。
 */
@Composable
fun SettingsScreen(
    prefs: Prefs,
    overlayGranted: Boolean,
    a11yAvailable: Boolean,
    onClose: () -> Unit,
    onOverlay: () -> Unit,
    onA11y: () -> Unit,
    onBubbleChanged: (Boolean) -> Unit,
) {
    var bubbleOn by remember { mutableStateOf(prefs.bool("bubbleOn", true)) }
    var useA11y by remember { mutableStateOf(prefs.bool("useA11y", true)) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().background(C.window).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().height(46.dp).background(C.panel), verticalAlignment = Alignment.CenterVertically) {
            BarButton("← 戻る", onClick = onClose)
            Text("⚙️ 設定", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(start = 8.dp))
        }
        Divider()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section("📷 キャプチャ") {
                SwitchRow("🔵 画面の端に ● を出す(タップでキャプチャウィンドウ)", bubbleOn) { bubbleOn = it; prefs.putBool("bubbleOn", it); onBubbleChanged(it) }
                StatusRow("他のアプリの上に表示する許可", overlayGranted, "許可する", onOverlay)
                SwitchRow("🤫 確認なしで撮影する(アクセシビリティ)", useA11y) { useA11y = it; prefs.putBool("useA11y", it) }
                StatusRow("アクセシビリティの「SimpleCap 画面撮影」", a11yAvailable, "設定を開く", onA11y)
                Text(
                    "ONにすると、撮影のたびに出る「画面の共有」の確認を省けます(Android 11 以降)。画面の内容を読み取ったり、操作したりはしません。OFF、または無効のときは、撮影のたびに画面共有の確認が出ます。",
                    fontSize = 12.sp, color = C.sub
                )
            }
            Section("🎥 ビデオ") {
                var on by remember { mutableStateOf(dev.simplecap.android.capture.TouchDots.isOn(ctx)) }
                val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                androidx.compose.runtime.DisposableEffect(owner) {
                    val ob = androidx.lifecycle.LifecycleEventObserver { _, e ->
                        if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) on = dev.simplecap.android.capture.TouchDots.isOn(ctx)
                    }
                    owner.lifecycle.addObserver(ob)
                    onDispose { owner.lifecycle.removeObserver(ob) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (on) "✅ ON" else "⚠️ OFF") + "  端末の「タップを表示」(開発者向けオプション)", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { dev.simplecap.android.capture.TouchDots.openSettings(ctx) }) { Text(if (on) "設定を開く(OFFにする)" else "設定を開く(ONにする)") }
                }
                Text(
                    "ONにして録画すると、指の位置に白い丸が出て、録画に写ります(スワイプは軌跡、2 本・3 本のスワイプは丸が 2 つ・3 つ並びます)。この設定はアプリから切り替えられないので、端末の設定で、録画の前にONにして、終わったらOFFに戻してください(どちらも、この「設定を開く」から行けます)。ONの間は、ふだんの操作でも丸が出ます。\n開発者向けオプションが出ていないときは、設定 → 端末情報 → ビルド番号を 7 回タップすると出ます。",
                    fontSize = 12.sp, color = C.sub
                )
            }
            Section("🗂️ 保存場所") {
                Text("キャプチャは、このアプリ専用のフォルダに保存します(PC 版の「保存先フォルダ」「Sync フォルダ」の設定はありません)。", fontSize = 12.sp, color = C.sub)
                Text(Library.dir(ctx).absolutePath, fontSize = 12.sp, color = C.text)
            }
            Section("ℹ️ バージョン") {
                Text("SimpleCap for Android 1.0.0", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        content()
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text((if (ok) "✅ " else "⚠️ ") + label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (!ok) TextButton(onClick = onClick) { Text(action) }
    }
}
