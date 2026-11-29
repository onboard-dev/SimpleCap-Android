package dev.simplecap.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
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
import dev.simplecap.android.editor.EditorCanvas
import dev.simplecap.android.editor.EditorModel
import dev.simplecap.android.editor.Tool
import java.io.File

private enum class Sheet(val title: String) {
    None(""), Props("🎨 プロパティ"), Layers("📚 レイヤ"), Files("🗂️ キャプチャ一覧")
}

/**
 * 縦画面: 画像を大きく見せ、下のツール列でツールを選ぶと、ツールパレット(プロパティ)が下からせり上がる。
 * レイヤ・一覧も同じように下から出す。
 */
@Composable
fun BrowseScreenPortrait(m: EditorModel, prefs: Prefs, files: List<File>, current: File?, rev: Int, a: BrowseActions, video: VideoHost? = null) {
    var sheet by remember { mutableStateOf(Sheet.None) }
    var menu by remember { mutableStateOf(false) }
    val has = m.doc != null

    Column(Modifier.fillMaxSize().background(C.panel).windowInsetsPadding(WindowInsets.safeDrawing)) {
        // 上のバー
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton("📷", onClick = a.onCapture)
            BarButton("💾", has, onClick = a.onSave)
            BarButton("↩️", m.canUndo.also { m.rev }, onClick = { m.undo() })
            BarButton("↪️", m.canRedo.also { m.rev }, onClick = { m.redo() })
            Spacer(Modifier.weight(1f))
            val d = m.doc
            Text(
                if (d != null) "${d.base.width}×${d.base.height}  ${(m.zoom * 100).toInt()}%" else "",
                fontSize = 11.sp, color = C.sub
            )
            Box {
                BarButton("⋯", onClick = { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    @Composable
                    fun item(t: String, en: Boolean = has, f: () -> Unit) =
                        DropdownMenuItem(text = { Text(t) }, enabled = en, onClick = { menu = false; f() })
                    item("📤 書き出し", f = a.onExport)
                    item("📋 コピー", f = a.onCopy)
                    item("✂️ 切り取り", f = a.onCut)
                    item("📥 貼り付け(レイヤ)", f = a.onPaste)
                    item("📋 クリップボードから新規", true, a.onPasteNew)
                    item("🔲 全体表示", f = { m.fitAll() })
                    item("1:1 等倍", f = { m.setZoomAt(1f, m.viewW / 2f, m.viewH / 2f, center = true) })
                    item("⚙️ 設定", true, a.onSettings)
                }
            }
        }
        Divider()
        // 画像
        Box(Modifier.weight(1f).fillMaxWidth()) {
            EditorCanvas(m)
            if (video != null && !video.full) VideoPlayer(video, full = false, modifier = Modifier.fillMaxSize())
            if (!has) {
                Text(
                    "📷 でキャプチャするか、🗂️ から画像を選んでください", color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp), fontSize = 14.sp
                )
            }
        }
        StatusBar(m)
        // せり上がるパレット
        AnimatedVisibility(
            sheet != Sheet.None,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
        ) {
            Column(Modifier.fillMaxWidth().height(290.dp).background(C.panel)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sheet.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    BarButton("▾ 閉じる", onClick = { sheet = Sheet.None })
                }
                when (sheet) {
                    Sheet.Props -> PropertiesPanel(m, prefs, Modifier.weight(1f).verticalScroll(rememberScrollState()), showTitle = false)
                    Sheet.Layers -> LayerList(m, Modifier.weight(1f))
                    Sheet.Files -> Tray(
                        files, current, rev,
                        BrowseActions(
                            a.onCapture, a.onSave, a.onExport, a.onCopy, a.onPaste, a.onPasteNew, a.onSettings,
                            onOpen = { a.onOpen(it); sheet = Sheet.None }, a.onDelete, a.onRename, a.onShare,
                            onCut = a.onCut
                        )
                    )
                    else -> {}
                }
            }
        }
        Divider()
        // 下のツール列
        Row(Modifier.fillMaxWidth().height(62.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            StripItem("🎨", "パレット", sheet == Sheet.Props) { sheet = if (sheet == Sheet.Props) Sheet.None else Sheet.Props }
            StripItem("📚", "レイヤ", sheet == Sheet.Layers) { sheet = if (sheet == Sheet.Layers) Sheet.None else Sheet.Layers }
            StripItem("🗂️", "一覧", sheet == Sheet.Files) { sheet = if (sheet == Sheet.Files) Sheet.None else Sheet.Files }
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(36.dp).background(C.line))
            for (t in Tool.entries) {
                StripItem(t.emoji, t.label, m.tool == t) {
                    if (m.tool == t && t != Tool.Select) sheet = if (sheet == Sheet.Props) Sheet.None else Sheet.Props
                    else { m.selectTool(t); sheet = if (t == Tool.Select) Sheet.None else Sheet.Props }
                }
            }
        }
    }
}

@Composable
private fun StripItem(emoji: String, label: String, checked: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.padding(horizontal = 2.dp, vertical = 5.dp).width(58.dp).fillMaxSize().clip(RoundedCornerShape(8.dp))
            .background(if (checked) C.accentBg else Color.Transparent).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Text(emoji, fontSize = 20.sp)
        Text(label, fontSize = 10.sp, color = C.text, maxLines = 1)
    }
}
