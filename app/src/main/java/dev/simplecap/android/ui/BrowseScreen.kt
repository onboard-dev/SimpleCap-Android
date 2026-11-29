package dev.simplecap.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.simplecap.android.Library
import dev.simplecap.android.Prefs
import dev.simplecap.android.editor.EditorCanvas
import dev.simplecap.android.editor.EditorModel
import dev.simplecap.android.editor.Tool
import dev.simplecap.android.model.ObjType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class BrowseActions(
    val onCapture: () -> Unit,
    val onSave: () -> Unit,
    val onExport: () -> Unit,
    val onCopy: () -> Unit,
    val onPaste: () -> Unit,
    val onPasteNew: () -> Unit,
    val onSettings: () -> Unit,
    val onOpen: (File) -> Unit,
    val onDelete: (File) -> Unit,
    val onRename: (File) -> Unit,
    val onShare: (File) -> Unit,
    val onCut: () -> Unit = {},
)

/** 横画面(PC 版と同じレイアウト): 上のバー / 左のツール / 中央のキャンバス / 右のパネル / 下の一覧。 */
@Composable
fun BrowseScreenLandscape(m: EditorModel, prefs: Prefs, files: List<File>, current: File?, rev: Int, a: BrowseActions, video: VideoHost? = null) {
    // 左のツール欄: 狭くするとアイコンだけの幅(ICON_W)にスナップする。rawW はドラッグ中の生の幅。
    var rawW by remember { mutableStateOf(prefs.float("ui.toolW", 122f).coerceIn(ICON_W, 260f)) }
    val toolW = snapW(rawW)
    var rightW by remember { mutableStateOf(prefs.float("ui.rightW", 262f).coerceIn(180f, 520f)) }
    Column(Modifier.fillMaxSize().background(C.panel).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(m, a)
        Divider()
        Row(Modifier.weight(1f).fillMaxWidth()) {
            ToolBar(m, a, toolW.dp, compact = toolW <= ICON_W)
            SplitHandle({ rawW = (rawW + it).coerceIn(ICON_W - 20f, 260f) }, { rawW = snapW(rawW); prefs.putFloat("ui.toolW", rawW) })
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    EditorCanvas(m)
                    if (m.doc == null) {
                        Text("下の一覧から画像を選ぶか、📷 キャプチャで撮影してください", color = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.align(Alignment.Center), fontSize = 15.sp)
                    }
                    // 動画はこの中(ブラウザウィンドウの中)で再生する。全画面のときは MainActivity が画面全体に出す
                    if (video != null && !video.full) VideoPlayer(video, full = false, modifier = Modifier.fillMaxSize())
                }
                StatusBar(m)
            }
            SplitHandle({ rightW = (rightW - it).coerceIn(180f, 520f) }, { prefs.putFloat("ui.rightW", rightW) })
            RightPanel(m, prefs, rightW.dp)
        }
        Divider()
        Tray(files, current, rev, a)
    }
}

// ---------------- 上のバー ----------------
@Composable
fun BarButton(label: String, enabled: Boolean = true, checked: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.padding(horizontal = 2.dp, vertical = 5.dp).clip(RoundedCornerShape(6.dp))
            .background(if (checked) C.accentBg else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 13.sp, color = if (enabled) C.text else Color(0xFFB0B4B9), maxLines = 1) }
}

@Composable
private fun BarSep() = Box(Modifier.padding(horizontal = 4.dp, vertical = 10.dp).width(1.dp).fillMaxHeight().background(C.line))

@Composable
private fun TopBar(m: EditorModel, a: BrowseActions) {
    var zoomMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(46.dp).background(C.panel).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        BarButton("📷 キャプチャ", onClick = a.onCapture)
        BarSep()
        BarButton("💾 保存", m.doc != null, onClick = a.onSave)
        BarButton("📤 書き出し", m.doc != null, onClick = a.onExport)
        BarButton("📋 コピー", m.doc != null, onClick = a.onCopy)
        BarButton("📥 貼り付け", m.doc != null, onClick = a.onPaste)
        BarButton("✂️ 切り取り", m.doc != null, onClick = a.onCut)
        BarSep()
        BarButton("↩️ 元に戻す", m.canUndo.also { m.rev }, onClick = { m.undo() })
        BarButton("↪️ やり直し", m.canRedo.also { m.rev }, onClick = { m.redo() })
        BarSep()
        BarButton("＋", m.doc != null, onClick = { m.zoomBy(1.25f) })
        BarButton("－", m.doc != null, onClick = { m.zoomBy(1f / 1.25f) })
        BarButton("1:1", m.doc != null, onClick = { m.setZoomAt(1f, m.viewW / 2f, m.viewH / 2f, center = true) })
        BarButton("🔲 全体", m.doc != null, onClick = { m.fitAll() })
        Box {
            BarButton("${(m.zoom * 100).toInt()}% ▾", m.doc != null, onClick = { zoomMenu = true })
            DropdownMenu(zoomMenu, { zoomMenu = false }) {
                for (z in listOf(25, 50, 75, 100, 150, 200, 300, 400, 800)) {
                    DropdownMenuItem(text = { Text("$z%") }, onClick = { zoomMenu = false; m.setZoomAt(z / 100f, m.viewW / 2f, m.viewH / 2f) })
                }
            }
        }
        BarSep()
        val d = m.doc
        Text(if (d != null) "${d.base.width} × ${d.base.height}" else "", fontSize = 12.sp, color = C.sub, modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.width(24.dp))
        BarButton("⚙️ 設定", onClick = a.onSettings)
    }
}

/** ドラッグで左右のパネルの幅を変えるつまみ(細い線 + つかみやすい 14dp の当たり)。onDelta は dp 単位。 */
@Composable
private fun SplitHandle(onDelta: (Float) -> Unit, onEnd: () -> Unit) {
    val dens = androidx.compose.ui.platform.LocalDensity.current.density
    val delta by androidx.compose.runtime.rememberUpdatedState(onDelta)
    val end by androidx.compose.runtime.rememberUpdatedState(onEnd)
    Box(
        Modifier.width(14.dp).fillMaxHeight().background(C.panel)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { end() }, onDragCancel = { end() }) { change, dx ->
                    change.consume(); delta(dx / dens)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(C.line))
        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFB8BDC4)))
    }
}

// ---------------- 左のツール ----------------
@Composable
private fun ToolBar(m: EditorModel, a: BrowseActions, w: Dp, compact: Boolean) {
    Column(Modifier.width(w).fillMaxHeight().background(C.panel).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp)) {
        fun group(vararg ts: Tool) = ts.toList()
        val groups = listOf(
            group(Tool.Select),
            group(Tool.Arrow, Tool.Line, Tool.Rect, Tool.Ellipse, Tool.Text, Tool.BalloonPointer, Tool.BalloonArrow, Tool.Number, Tool.NumberPin, Tool.Highlight, Tool.Mosaic),
            group(Tool.Crop, Tool.CutV, Tool.CutH, Tool.Fill, Tool.ClearColor),
        )
        for ((gi, g) in groups.withIndex()) {
            if (gi > 0) Divider(Modifier.padding(vertical = 4.dp))
            for (t in g) ToolItem(t.emoji, t.label, m.tool == t, compact) { m.selectTool(t) }
        }
        Divider(Modifier.padding(vertical = 4.dp))
        ToolItem("📋", "新規貼付", false, compact, a.onPasteNew)
    }
}

private fun snapW(w: Float) = if (w < SNAP_W) ICON_W else w.coerceIn(TEXT_MIN_W, 260f)
private const val ICON_W = 52f      // アイコンだけのときの幅(dp)
private const val SNAP_W = 86f      // これより狭くしようとするとアイコン幅にスナップ
private const val TEXT_MIN_W = 100f // 文字つきの最小幅

@Composable
private fun ToolItem(emoji: String, label: String, checked: Boolean, compact: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(6.dp))
            .background(if (checked) C.accentBg else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = if (compact) 0.dp else 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.Start
    ) {
        Text(emoji, fontSize = if (compact) 18.sp else 16.sp, modifier = if (compact) Modifier else Modifier.width(26.dp))
        if (!compact) Text(label, fontSize = 13.sp, color = C.text, maxLines = 1)
    }
}

@Composable
fun StatusBar(m: EditorModel) {
    Box(Modifier.fillMaxWidth().height(26.dp).background(C.panel), contentAlignment = Alignment.CenterStart) {
        Text(if (m.status.isNotEmpty()) m.status else m.hint(), fontSize = 12.sp, color = C.sub, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

// ---------------- 右のパネル(プロパティ + レイヤ) ----------------
private val DashNames = listOf("実線", "細かなドット", "短い破線", "長い破線")

@Composable
fun PropertiesPanel(m: EditorModel, prefs: Prefs, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val rv = m.rev
    Column(modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        if (showTitle) Text("🎨 プロパティ", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
        ColorRow("線/文字の色", m.curStroke, "stroke", prefs, false) { c -> m.applyProps(stroke = android.graphics.Color.argb(255, android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))) }
        ColorRow("塗りの色", m.curFill, "fill", prefs, true) { c ->
            if (android.graphics.Color.alpha(c) == 0) m.applyProps(fill = android.graphics.Color.TRANSPARENT)
            else {
                val pct = if (m.curFillAlpha == 0) 100 else m.curFillAlpha
                m.applyProps(fill = android.graphics.Color.argb(pct * 255 / 100, android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c)))
            }
        }
        NumRow("塗り 不透明度 %  (0=透明)", m.curFillAlpha.toFloat(), 0f, 100f) { m.setFillAlpha(it.toInt()) }
        NumRow("線の太さ / モザイクの粗さ", m.curWidth, 0f, 40f) { m.applyProps(width = it) }
        DashPicker(m)
        Row(Modifier.fillMaxWidth().clickable { m.applyBoth(!m.curBoth) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(m.curBoth, { m.applyBoth(it) })
            Text("↔️ 始点にも矢印", fontSize = 12.sp)
        }
        NumRow("文字サイズ / 番号の大きさ", m.curFont, 8f, 200f) { m.applyProps(font = it) }
        NumRow("🪣塗り・🪄透明化の許容範囲 %", m.tolerance.toFloat(), 0f, 100f) { m.tolerance = it.toInt() }
    }
}

@Composable
private fun DashPicker(m: EditorModel) {
    var open by remember { mutableStateOf(false) }
    Text("線の種類", fontSize = 12.sp, color = C.sub, modifier = Modifier.padding(top = 4.dp))
    Box {
        Row(Modifier.fillMaxWidth().height(34.dp).border(1.dp, C.line, RoundedCornerShape(6.dp)).clickable { open = true }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            DashSample(m.curDash)
            Text(DashNames[m.curDash.coerceIn(0, 3)], fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp).weight(1f))
            Text("▾")
        }
        DropdownMenu(open, { open = false }) {
            for (i in 0..3) DropdownMenuItem(text = { Row(verticalAlignment = Alignment.CenterVertically) { DashSample(i); Text(DashNames[i], modifier = Modifier.padding(start = 8.dp)) } },
                onClick = { open = false; m.applyDash(i) })
        }
    }
}

@Composable
private fun DashSample(dash: Int) {
    androidx.compose.foundation.Canvas(Modifier.size(54.dp, 14.dp)) {
        val p = android.graphics.Paint().apply { color = android.graphics.Color.DKGRAY; style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f * density; isAntiAlias = true }
        dev.simplecap.android.model.Draw.applyDash(p, dash)
        drawContext.canvas.nativeCanvas.drawLine(2f, size.height / 2, size.width - 2f, size.height / 2, p)
    }
}

@Composable
fun LayerList(m: EditorModel, modifier: Modifier = Modifier) {
    val rv = m.rev
    val d = m.doc
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📚 レイヤ (上が手前)", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            SmallBtn("⬆") { m.moveLayer(1) }
            SmallBtn("⬇") { m.moveLayer(-1) }
            SmallBtn("🗑") { m.deleteSelected() }
            SmallBtn("🧩統合", 54.dp) { m.mergeAllLayers() }
        }
        if (d == null) return
        val objs = remember(rv, d.objs.size) { d.objs.reversed() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp)) {
            items(objs) { o ->
                val sel = m.selected === o
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (sel) C.accentBg else Color.Transparent)
                    .clickable { m.selectTool(Tool.Select); m.select(o) }.padding(vertical = 0.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(o.visible, { m.toggleVisible(o) }, modifier = Modifier.size(40.dp))
                    Text(o.displayName, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (m.bgSelected) C.accentBg else Color.Transparent)
                    .clickable { m.selectTool(Tool.Select); m.selectBg(true) }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Text("🖼️") }
                    Text("背景画像", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun SmallBtn(t: String, w: Dp = 34.dp, onClick: () -> Unit) {
    Box(Modifier.padding(start = 3.dp).width(w).height(30.dp).clip(RoundedCornerShape(5.dp)).border(1.dp, C.line, RoundedCornerShape(5.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, fontSize = if (t.length > 2) 11.sp else 14.sp, maxLines = 1)
    }
}

@Composable
private fun RightPanel(m: EditorModel, prefs: Prefs, w: Dp) {
    Column(Modifier.width(w).fillMaxHeight().background(C.panel)) {
        PropertiesPanel(m, prefs, Modifier.weight(1.8f).verticalScroll(rememberScrollState()))
        Box(Modifier.fillMaxWidth().height(5.dp).background(C.line))
        LayerList(m, Modifier.weight(1f))
    }
}

// ---------------- 下の一覧 ----------------
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tray(files: List<File>, current: File?, rev: Int, a: BrowseActions) {
    val state = rememberLazyListState()
    LaunchedEffect(current, files.size) {
        val i = files.indexOf(current)
        if (i >= 0) state.animateScrollToItem(i)
    }
    Box(Modifier.fillMaxWidth().height(112.dp).background(C.panel)) {
        if (files.isEmpty()) {
            Text("まだキャプチャがありません", color = C.sub, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center))
        }
        LazyRow(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp), state = state, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(files, key = { it.path }) { f ->
                var menu by remember { mutableStateOf(false) }
                val sel = f == current
                Column(
                    Modifier.width(120.dp).fillMaxHeight().clip(RoundedCornerShape(6.dp))
                        .background(if (sel) C.accentBg else Color.White)
                        .border(if (sel) 2.dp else 1.dp, if (sel) C.accent else C.line, RoundedCornerShape(6.dp))
                        .combinedClickable(onClick = { a.onOpen(f) }, onLongClick = { menu = true }),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Thumb(f, rev, Modifier.weight(1f).fillMaxWidth().padding(3.dp))
                    Text(Library.displayName(f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = C.text, modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp))
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("✏️ 名前の変更") }, onClick = { menu = false; a.onRename(f) })
                        DropdownMenuItem(text = { Text("📤 共有") }, onClick = { menu = false; a.onShare(f) })
                        DropdownMenuItem(text = { Text("🗑️ 削除") }, onClick = { menu = false; a.onDelete(f) })
                    }
                }
            }
        }
    }
}

@Composable
fun Thumb(f: File, rev: Int, modifier: Modifier) {
    var bmp by remember(f.path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(f.path, f.lastModified(), rev) {
        bmp = withContext(Dispatchers.IO) { Library.thumb(f, 256) }
    }
    val b = bmp
    Box(modifier) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        else Box(Modifier.matchParentSize().background(Color(0xFFEEEEEE)))
        if (Library.isVideo(f)) {
            Text(
                "▶", color = Color.White, fontSize = 18.sp,
                modifier = Modifier.align(Alignment.Center).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}
